#ifndef KEYBOARD_WANDER_COMPOSITE_LM_HPP_
#define KEYBOARD_WANDER_COMPOSITE_LM_HPP_

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <memory>
#include <string>
#include <string_view>
#include <unordered_map>
#include <unordered_set>
#include <utility>
#include <vector>

#include "McBopomofoLM.h"
#include "gramambular2/language_model.h"
#include "keyboard_wander_core.h"
#include "overlay_dict.hpp"

namespace keyboard_wander {

enum class UserPhraseSource : uint8_t {
  kExternal = 0,
  kAuto = 1,
  kManual = 2,
};

struct WeightedUserPhraseEntry {
  std::string_view phrase;
  uint32_t weight = 100u;
  UserPhraseSource source = UserPhraseSource::kManual;
};

struct MountedOverlayPack {
  std::string pack_id;
  std::unique_ptr<OverlayDict> dict;
  int32_t priority = 0;
  int32_t weight_x100 = 100;
};

// Unified LanguageModel facade wrapping upstream MIT McBopomofoLM WITHOUT forking third_party/:
//  1. Preserves real McBopomofo data.txt log10 scale (-8.00 .. -1.81) across all layers.
//  2. Replaces flat 0.0 UserPhrasesLM scoring with source-tiered, log10-weight-mapped scoring:
//       - manual:   [-2.80, -1.20] (multi-char); topBuiltin + 1e-6 + 1e-7*nw (single-char)
//       - auto:     [-4.80, -3.40] (multi-char); gentle boost on existing words
//       - external: [-6.20, -4.20] (multi-char); gentle boost on existing words (never rips apart
//                   adjacent built-in phrases when bulk-importing thousands of words)
//  3. Feeds zero-copy mmap TopicPack (kind=4) & DictPatch (kind=5) overlays directly into
//     ReadingGrid spans (1..8 syllables) with single-syllable safety clamping and PROTECT_TOP1
//     dominance over overlapping TopicPack boosts/blocks (DictPatch always applied last).
//  4. Zero-copy string_view index backed by fk_secure_zero-wiped buffer; instant O(1) toggle
//     for Armor Mode without reparsing.
class CompositeLanguageModel final : public Formosa::Gramambular2::LanguageModel {
 public:
  using Unigram = Formosa::Gramambular2::LanguageModel::Unigram;

  static constexpr uint32_t kMinWeight = 1u;
  static constexpr uint32_t kMaxWeight = 1000000u;
  static constexpr uint32_t kDefaultWeight = 100u;

  // Multi-syllable calibrated log10 score bands (aligned with McBopomofo data.txt p50=-6.33, p90=-5.12, p99=-4.01)
  static constexpr double kManualMinScore = -2.80;
  static constexpr double kManualSpan = 1.60;      // -> [-2.80, -1.20]; w=100 -> -2.27
  static constexpr double kAutoMinScore = -4.80;
  static constexpr double kAutoSpan = 1.40;        // -> [-4.80, -3.40]; w=100 -> -4.33
  static constexpr double kExternalMinScore = -6.20;
  static constexpr double kExternalSpan = 2.00;    // -> [-6.20, -4.20]; w=100 -> -5.53

  static constexpr double kTopicPackAddBase = -5.20;
  static constexpr double kTopicPackAddMin = -6.50;
  static constexpr double kTopicPackBoostCap = -0.50;
  static constexpr double kDictPatchBoostCap = -0.30;
  static constexpr double kTopicPackProtectScore = -0.10;
  static constexpr double kDictPatchProtectScore = -0.05;
  static constexpr double kOverlayDemoteFloor = -50.0;

  CompositeLanguageModel(std::shared_ptr<McBopomofo::McBopomofoLM> base_lm,
                         const std::vector<MountedOverlayPack>* mounted_packs,
                         const OverlayDict* dictpatch,
                         const uint32_t* style_profile)
      : base_lm_(std::move(base_lm)),
        mounted_packs_(mounted_packs),
        dictpatch_(dictpatch),
        style_profile_(style_profile) {}

  ~CompositeLanguageModel() override { clearUserPhrases(); }

  CompositeLanguageModel(const CompositeLanguageModel&) = delete;
  CompositeLanguageModel& operator=(const CompositeLanguageModel&) = delete;

  void setUserPhrasesEnabled(bool enabled) { user_phrases_enabled_ = enabled; }
  bool isUserPhrasesEnabled() const { return user_phrases_enabled_; }

  // Parses lines in either:
  //   - Extended 4-col format: "phrase reading weight source\n" (source: m/a/e or manual/auto/external)
  //   - Legacy 2-col format:   "phrase reading\n" (defaults to weight=100, source=manual)
  // Zero-copy string_view keys/values point strictly into user_phrases_buf_.
  void setUserPhrases(const char* utf8_lines, size_t len) {
    // Drop all string_view references BEFORE mutating/zeroing user_phrases_buf_.
    user_index_.clear();
    if (!user_phrases_buf_.empty()) {
      fk_secure_zero(user_phrases_buf_.data(), user_phrases_buf_.size());
    }
    if (!utf8_lines || len == 0u) {
      user_phrases_buf_.clear();
      user_phrases_buf_.shrink_to_fit();
      return;
    }

    user_phrases_buf_.assign(utf8_lines, len);
    const char* cur = user_phrases_buf_.data();
    const char* end = cur + user_phrases_buf_.size();
    user_index_.reserve(std::min<size_t>(16384u, (len / 32u) + 16u));

    while (cur < end) {
      const char* nl = static_cast<const char*>(std::memchr(cur, '\n', static_cast<size_t>(end - cur)));
      const char* line_end = nl ? nl : end;
      while (line_end > cur && (*(line_end - 1) == '\r' || *(line_end - 1) == ' ' || *(line_end - 1) == '\t')) {
        --line_end;
      }
      const char* p = cur;
      while (p < line_end && (*p == ' ' || *p == '\t')) ++p;

      if (p < line_end && *p != '#') {
        auto nextTok = [&]() -> std::string_view {
          while (p < line_end && (*p == ' ' || *p == '\t')) ++p;
          const char* start = p;
          while (p < line_end && *p != ' ' && *p != '\t') ++p;
          return std::string_view(start, static_cast<size_t>(p - start));
        };

        std::string_view phrase = nextTok();
        std::string_view reading = nextTok();
        if (!phrase.empty() && !reading.empty()) {
          std::string_view tok2 = nextTok();
          std::string_view tok3 = nextTok();

          uint32_t weight = kDefaultWeight;
          UserPhraseSource src = UserPhraseSource::kManual;
          if (!tok2.empty()) {
            uint32_t parsed_w = 0u;
            if (parseUint32(tok2, &parsed_w)) {
              weight = std::clamp(parsed_w, kMinWeight, kMaxWeight);
              if (!tok3.empty()) {
                src = parseSource(tok3, UserPhraseSource::kManual);
              }
            } else {
              // Tolerate "phrase reading source" without explicit weight
              src = parseSource(tok2, UserPhraseSource::kManual);
            }
          }

          auto& vec = user_index_[reading];
          bool merged = false;
          for (auto& existing : vec) {
            if (existing.phrase == phrase) {
              if (static_cast<uint8_t>(src) > static_cast<uint8_t>(existing.source)) {
                existing.source = src;
              }
              if (weight > existing.weight) {
                existing.weight = weight;
              }
              merged = true;
              break;
            }
          }
          if (!merged) {
            vec.push_back(WeightedUserPhraseEntry{phrase, weight, src});
          }
        }
      }

      cur = nl ? (nl + 1) : end;
    }
  }

  void clearUserPhrases() {
    // Swap with an empty map so the hash bucket array is actually released on trimMemory(2).
    std::unordered_map<std::string_view, std::vector<WeightedUserPhraseEntry>>().swap(user_index_);
    if (!user_phrases_buf_.empty()) {
      fk_secure_zero(user_phrases_buf_.data(), user_phrases_buf_.size());
      user_phrases_buf_.clear();
      user_phrases_buf_.shrink_to_fit();
    }
  }

  // Returns true iff active overlays (TopicPack or DictPatch) currently assert (reading, phrase)
  // as the winning highest-priority PROTECT_TOP1 pin under the active style_profile_, without
  // being superseded by a higher-priority PROTECT_TOP1 or blocked by DictPatch.
  bool isOverlayProtected(const std::string& reading, const std::string& phrase) const {
    if (reading.empty() || phrase.empty()) return false;
    const uint32_t style = style_profile_ ? *style_profile_ : static_cast<uint32_t>(FK_STYLE_BALANCED);
    std::string winning_protected;
    std::vector<OverlayHit> hits;

    if (mounted_packs_) {
      for (auto rit = mounted_packs_->rbegin(); rit != mounted_packs_->rend(); ++rit) {
        if (!rit->dict || !rit->dict->isLoaded()) continue;
        hits.clear();
        rit->dict->lookup(reading, style, &hits);
        for (const auto& h : hits) {
          if (h.action == kOverlayActionProtectTop1 && !h.text.empty()) {
            winning_protected.assign(h.text.data(), h.text.size());
          }
        }
      }
    }
    if (dictpatch_ && dictpatch_->isLoaded()) {
      hits.clear();
      dictpatch_->lookup(reading, style, &hits);
      for (const auto& h : hits) {
        if (h.action == kOverlayActionBlock && !winning_protected.empty() &&
            h.text == winning_protected) {
          winning_protected.clear();
        } else if (h.action == kOverlayActionProtectTop1 && !h.text.empty()) {
          winning_protected.assign(h.text.data(), h.text.size());
        }
      }
    }
    return !winning_protected.empty() && winning_protected == phrase;
  }

  std::vector<Unigram> getUnigrams(const std::string& key) override {
    if (!base_lm_) return {};
    if (key == " ") return base_lm_->getUnigrams(key);

    std::vector<Unigram> unigrams = base_lm_->getUnigrams(key);
    const bool has_user = user_phrases_enabled_ && !user_index_.empty();
    const bool has_overlays = hasActiveOverlays();
    if (!has_user && !has_overlays) {
      return unigrams;
    }

    auto uit = has_user ? user_index_.find(std::string_view(key)) : user_index_.end();
    const bool user_hit = has_user && (uit != user_index_.end());
    if (!user_hit && !has_overlays) {
      // Hot-path fast exit: zero scan & zero sort when user_index_ misses and no overlays mounted.
      return unigrams;
    }

    const bool is_multi = (key.find('-') != std::string::npos);

    // Compute baseline top real score from built-in data.txt (ignoring MACRO@ entries).
    bool has_builtin = false;
    double top_builtin = -6.0;
    for (const auto& u : unigrams) {
      if (u.value().empty() || isMacroValue(u.value())) continue;
      if (!has_builtin || u.score() > top_builtin) {
        top_builtin = u.score();
        has_builtin = true;
      }
    }
    const double base_top = has_builtin ? top_builtin : -6.0;
    bool modified = false;

    // Step 1: Merge WeightedUserPhrases (manual / auto / external)
    if (user_hit) {
      modified = true;
      for (const auto& up : uit->second) {
          const double nw = normWeight(up.weight);
          auto existing = findUnigram(unigrams, up.phrase);
          if (is_multi) {
            double sc = 0.0;
            switch (up.source) {
              case UserPhraseSource::kManual: {
                const double target = kManualMinScore + kManualSpan * nw;
                sc = (existing != unigrams.end()) ? std::max(existing->score(), target) : target;
                break;
              }
              case UserPhraseSource::kAuto: {
                if (existing != unigrams.end()) {
                  sc = std::max(existing->score(),
                                std::min(existing->score() + 0.35 + 0.55 * nw, -3.40));
                } else {
                  sc = kAutoMinScore + kAutoSpan * nw;
                }
                break;
              }
              case UserPhraseSource::kExternal: {
                if (existing != unigrams.end()) {
                  sc = std::max(existing->score(),
                                std::min(existing->score() + 0.10 + 0.30 * nw, -4.20));
                } else {
                  sc = kExternalMinScore + kExternalSpan * nw;
                }
                break;
              }
            }
            upsertUnigram(unigrams, existing, up.phrase, sc);
          } else {
            // Single-syllable protection: never let single-char user phrases overpower multi-char words!
            double sc = 0.0;
            switch (up.source) {
              case UserPhraseSource::kManual: {
                const double target = base_top + 1e-6 + 1e-7 * nw;
                sc = (existing != unigrams.end()) ? std::max(existing->score(), target) : target;
                break;
              }
              case UserPhraseSource::kAuto: {
                if (existing != unigrams.end()) {
                  sc = std::max(existing->score(),
                                std::min(existing->score() + 0.08 * nw, base_top + 1e-7));
                } else {
                  sc = std::min(base_top - 0.5, -5.5 + 0.5 * nw);
                }
                break;
              }
              case UserPhraseSource::kExternal: {
                if (existing != unigrams.end()) {
                  sc = std::max(existing->score(),
                                std::min(existing->score() + 0.05 * nw, base_top + 5e-8));
                } else {
                  sc = std::min(base_top - 0.5, -5.5 + 0.5 * nw);
                }
                break;
              }
            }
            upsertUnigram(unigrams, existing, up.phrase, sc);
          }
        }
    }

    // Step 2: Merge zero-copy mmap TopicPack (lowest -> highest priority) then DictPatch LAST.
    if (has_overlays) {
      const uint32_t style = style_profile_ ? *style_profile_ : static_cast<uint32_t>(FK_STYLE_BALANCED);
      std::unordered_set<std::string> protected_texts;
      if (mounted_packs_) {
        size_t pack_rank = 0u;
        for (auto rit = mounted_packs_->rbegin(); rit != mounted_packs_->rend(); ++rit, ++pack_rank) {
          if (!rit->dict || !rit->dict->isLoaded()) continue;
          float w = static_cast<float>(rit->weight_x100) / 100.0f;
          if (w <= 0.0f) w = 1.0f;
          if (applyOverlayToUnigrams(*rit->dict, key, style, w, /*is_dictpatch=*/false, pack_rank,
                                     is_multi, base_top, &unigrams, &protected_texts)) {
            modified = true;
          }
        }
      }
      if (dictpatch_ && dictpatch_->isLoaded()) {
        if (applyOverlayToUnigrams(*dictpatch_, key, style, 1.0f, /*is_dictpatch=*/true, 0u,
                                   is_multi, base_top, &unigrams, &protected_texts)) {
          modified = true;
        }
      }
    }

    if (modified) {
      // Ensure descending score order for BOTH ReadingGrid and direct getUnigrams() callers.
      std::stable_sort(unigrams.begin(), unigrams.end(),
                       [](const Unigram& a, const Unigram& b) { return a.score() > b.score(); });
    }
    return unigrams;
  }

  bool hasUnigrams(const std::string& key) override {
    if (!base_lm_) return false;
    if (key == " ") return true;
    if (!hasActiveOverlays()) {
      if (user_phrases_enabled_ && user_index_.find(std::string_view(key)) != user_index_.end()) {
        return true;
      }
      return base_lm_->hasUnigrams(key);
    }
    return !getUnigrams(key).empty();
  }

 private:
  static bool isMacroValue(const std::string& v) {
    return v.size() >= 6u && v.compare(0u, 6u, "MACRO@") == 0;
  }

  static double normWeight(uint32_t weight) {
    const double w = static_cast<double>(std::clamp(weight, kMinWeight, kMaxWeight));
    return std::log10(w) / 6.0;
  }

  static bool parseUint32(std::string_view s, uint32_t* out) {
    if (s.empty() || s.size() > 10u) return false;
    uint64_t v = 0u;
    for (char c : s) {
      if (c < '0' || c > '9') return false;
      v = v * 10u + static_cast<uint64_t>(c - '0');
      if (v > 0xFFFFFFFFull) return false;
    }
    *out = static_cast<uint32_t>(v);
    return true;
  }

  static UserPhraseSource parseSource(std::string_view s, UserPhraseSource fallback) {
    if (s == "m" || s == "manual") return UserPhraseSource::kManual;
    if (s == "a" || s == "auto") return UserPhraseSource::kAuto;
    if (s == "e" || s == "external") return UserPhraseSource::kExternal;
    return fallback;
  }

  static std::vector<Unigram>::iterator findUnigram(std::vector<Unigram>& unigrams,
                                                    std::string_view phrase) {
    return std::find_if(unigrams.begin(), unigrams.end(),
                        [&](const Unigram& u) { return u.value() == phrase; });
  }

  static void upsertUnigram(std::vector<Unigram>& unigrams,
                            std::vector<Unigram>::iterator it,
                            std::string_view phrase,
                            double score) {
    if (it != unigrams.end()) {
      std::string raw = it->rawValue();
      *it = Unigram(std::string(phrase), score, std::move(raw));
    } else {
      unigrams.emplace_back(std::string(phrase), score);
    }
  }

  bool hasActiveOverlays() const {
    if (dictpatch_ && dictpatch_->isLoaded()) return true;
    if (mounted_packs_) {
      for (const auto& p : *mounted_packs_) {
        if (p.dict && p.dict->isLoaded()) return true;
      }
    }
    return false;
  }

  static bool applyOverlayToUnigrams(const OverlayDict& dict,
                                     const std::string& key,
                                     uint32_t style_profile,
                                     float weight_scale,
                                     bool is_dictpatch,
                                     size_t pack_rank,
                                     bool is_multi,
                                     double base_top,
                                     std::vector<Unigram>* unigrams,
                                     std::unordered_set<std::string>* protected_texts) {
    std::vector<OverlayHit> hits;
    dict.lookup(key, style_profile, &hits);
    if (hits.empty()) return false;

    for (const auto& hit : hits) {
      if (hit.text.empty()) continue;
      std::string phrase(hit.text);

      if (hit.action == kOverlayActionBlock) {
        if (!is_dictpatch && protected_texts->count(phrase) > 0u) continue;
        unigrams->erase(
            std::remove_if(unigrams->begin(), unigrams->end(),
                           [&](const Unigram& u) { return u.value() == phrase; }),
            unigrams->end());
        if (is_dictpatch) {
          protected_texts->erase(phrase);
        }
        continue;
      }

      auto it = findUnigram(*unigrams, phrase);
      const double delta = static_cast<double>(hit.score_delta) * static_cast<double>(weight_scale);

      if (hit.action == kOverlayActionProtectTop1) {
        double prot_sc = 0.0;
        const double rank_step = static_cast<double>(std::min<size_t>(pack_rank, 15u));
        if (is_multi) {
          // Strictly monotonic: DictPatch (-0.05) > higher-priority TopicPack > lower-priority TopicPack (-0.12)
          const double base_prot = is_dictpatch ? kDictPatchProtectScore
                                                : (-0.12 + rank_step * 0.002);
          const double tie = std::clamp(delta, -50.0, 50.0) * 1e-5;
          prot_sc = base_prot + tie;
        } else {
          // Single-syllable PROTECT stays tightly above top built-in single char so multi-char
          // phrases starting with this syllable are NEVER torn apart, while preserving pack priority.
          prot_sc = base_top + (is_dictpatch ? 0.02 : (0.012 + rank_step * 0.0004));
        }
        upsertUnigram(*unigrams, it, phrase, prot_sc);
        protected_texts->insert(std::move(phrase));
        continue;
      }

      // kOverlayActionBoostOrAdd
      if (!is_dictpatch && protected_texts->count(phrase) > 0u) {
        continue;
      }
      if (it != unigrams->end()) {
        double next_sc = it->score();
        if (is_multi) {
          const double hi = is_dictpatch ? kDictPatchBoostCap : kTopicPackBoostCap;
          next_sc = (delta >= 0.0)
                        ? std::max(it->score(), std::min(it->score() + delta, hi))
                        : std::max(it->score() + delta, kOverlayDemoteFloor);
        } else {
          const double hi = base_top + 0.01;
          next_sc = (delta >= 0.0)
                        ? std::max(it->score(), std::min(it->score() + delta, hi))
                        : std::max(it->score() + delta, kOverlayDemoteFloor);
        }
        upsertUnigram(*unigrams, it, phrase, next_sc);
      } else if (delta >= 0.0) {
        double add_sc = 0.0;
        if (is_multi) {
          const double hi = is_dictpatch ? kDictPatchBoostCap : kTopicPackBoostCap;
          add_sc = std::clamp(kTopicPackAddBase + delta, kTopicPackAddMin, hi);
        } else {
          const double single_cap = (delta > 0.0) ? (base_top + 0.01) : (base_top - 0.01);
          add_sc = std::min(single_cap, kTopicPackAddBase + delta);
        }
        unigrams->emplace_back(std::move(phrase), add_sc);
      }
    }
    return true;
  }

  std::shared_ptr<McBopomofo::McBopomofoLM> base_lm_;
  const std::vector<MountedOverlayPack>* mounted_packs_ = nullptr;
  const OverlayDict* dictpatch_ = nullptr;
  const uint32_t* style_profile_ = nullptr;
  std::string user_phrases_buf_;
  std::unordered_map<std::string_view, std::vector<WeightedUserPhraseEntry>> user_index_;
  bool user_phrases_enabled_ = true;
};

}  // namespace keyboard_wander

#endif  // KEYBOARD_WANDER_COMPOSITE_LM_HPP_
