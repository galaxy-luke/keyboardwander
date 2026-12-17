#ifndef KEYBOARD_WANDER_PINYIN_ENGINE_HPP_
#define KEYBOARD_WANDER_PINYIN_ENGINE_HPP_

#include <algorithm>
#include <cctype>
#include <cstdint>
#include <string>
#include <string_view>
#include <unordered_set>
#include <vector>

#include "fkdict_reader.hpp"
#include "mapped_file.hpp"

namespace keyboard_wander {

// Zero-copy mmap Pinyin / Double-Pinyin / Fuzzy-Pinyin sentence decoder
// backed by fk_pinyin.fkdict (compiled 100% from MIT McBopomofo data.txt, zero GPL).
class PinyinEngine {
 public:
  struct Hit {
    std::string_view phrase;
    float score;
  };

  struct DecodeResult {
    std::string best_sentence;
    std::string segmented_pinyin;
    float best_score = -1e9f;
    bool has_valid_full = false;
    bool has_multichar = false;
    std::vector<std::pair<std::string, float>> candidates;
  };

#pragma pack(push, 1)
  struct KeyEntry {
    uint64_t key;
    uint32_t posting_start;
    uint16_t posting_count;
    uint16_t reserved;
  };
  struct Posting {
    uint32_t str_offset;
    uint16_t str_len;
    int16_t score_x100;
  };
#pragma pack(pop)

  static_assert(sizeof(KeyEntry) == 16);
  static_assert(sizeof(Posting) == 8);

  bool load(ReadOnlyMappedFile&& mapped) {
    close();
    if (!mapped.isOpen()) return false;
    const FkDictHeader* hdr = nullptr;
    if (!validateFkDictHeader(mapped.bytes(), mapped.length(), kFkDictKindPinyin, &hdr)) {
      return false;
    }
    uint64_t t0_end = static_cast<uint64_t>(hdr->table0_offset) +
                      static_cast<uint64_t>(hdr->table0_count) * sizeof(KeyEntry);
    uint64_t t1_end = static_cast<uint64_t>(hdr->table1_offset) +
                      static_cast<uint64_t>(hdr->table1_count) * sizeof(Posting);
    if (t0_end > mapped.length() || t1_end > mapped.length()) return false;
    mapped_ = std::move(mapped);
    hdr_ = hdr;
    keys_ = reinterpret_cast<const KeyEntry*>(mapped_.bytes() + hdr->table0_offset);
    key_count_ = hdr->table0_count;
    postings_ = reinterpret_cast<const Posting*>(mapped_.bytes() + hdr->table1_offset);
    posting_count_ = hdr->table1_count;
    strpool_ = mapped_.chars() + hdr->strpool_offset;
    strpool_size_ = hdr->strpool_size;
    return true;
  }

  void close() {
    mapped_.close();
    hdr_ = nullptr;
    keys_ = nullptr;
    key_count_ = 0;
    postings_ = nullptr;
    posting_count_ = 0;
    strpool_ = nullptr;
    strpool_size_ = 0;
  }

  bool isLoaded() const { return hdr_ != nullptr; }
  size_t mappedBytes() const { return mapped_.length(); }

  size_t lookupRawKey(const std::string& key_str, Hit* out_hits, size_t max_out) const {
    if (!hdr_ || !out_hits || max_out == 0 || key_str.empty()) return 0;
    uint64_t h = fnv1a64(key_str.data(), key_str.size());
    uint32_t lo = 0, hi = key_count_;
    while (lo < hi) {
      uint32_t mid = lo + ((hi - lo) >> 1);
      if (keys_[mid].key < h) lo = mid + 1;
      else hi = mid;
    }
    if (lo >= key_count_ || keys_[lo].key != h) return 0;
    const KeyEntry& e = keys_[lo];
    size_t written = 0;
    uint64_t end64 = std::min<uint64_t>(
        static_cast<uint64_t>(e.posting_start) + e.posting_count, posting_count_);
    for (uint64_t i = e.posting_start; i < end64 && written < max_out; ++i) {
      const Posting& p = postings_[i];
      if (static_cast<uint64_t>(p.str_offset) + p.str_len <= strpool_size_) {
        out_hits[written++] = Hit{
            std::string_view(strpool_ + p.str_offset, p.str_len),
            static_cast<float>(p.score_x100) / 100.0f,
        };
      }
    }
    return written;
  }

  bool isValidSyllable(const std::string& syl) const {
    if (syl.empty() || syl.size() > 6) return false;
    Hit h[1];
    return lookupRawKey("f:" + syl, h, 1) > 0;
  }

  // Expands a single syllable into exact + enabled Fuzzy Pinyin equivalents (bounded <= 4).
  std::vector<std::pair<std::string, float>> expandFuzzySyllable(const std::string& syl,
                                                                 uint32_t fuzzy_mask) const {
    std::vector<std::pair<std::string, float>> out;
    out.emplace_back(syl, 0.0f);
    if (fuzzy_mask == 0u || syl.empty()) return out;

    auto addIfValid = [&](const std::string& cand, float pen) {
      if (cand == syl) return;
      for (const auto& kv : out) {
        if (kv.first == cand) return;
      }
      if (out.size() < 4 && isValidSyllable(cand)) {
        out.emplace_back(cand, pen);
      }
    };

    // Initial fuzzy pairs
    struct PairRule { uint32_t bit; const char* a; const char* b; };
    static const PairRule kInitRules[] = {
        {FK_FUZZY_Z_ZH, "zh", "z"},
        {FK_FUZZY_C_CH, "ch", "c"},
        {FK_FUZZY_S_SH, "sh", "s"},
        {FK_FUZZY_N_L, "n", "l"},
        {FK_FUZZY_F_H, "f", "h"},
        {FK_FUZZY_R_L, "r", "l"},
    };
    for (const auto& r : kInitRules) {
      if ((fuzzy_mask & r.bit) == 0u) continue;
      size_t la = std::strlen(r.a), lb = std::strlen(r.b);
      if (syl.size() > la && syl.compare(0, la, r.a) == 0) {
        addIfValid(std::string(r.b) + syl.substr(la), -0.18f);
      } else if (syl.size() > lb && syl.compare(0, lb, r.b) == 0) {
        // Avoid matching "zh" when checking "z"
        if (!(lb == 1 && syl.size() > 1 && syl[1] == 'h')) {
          addIfValid(std::string(r.a) + syl.substr(lb), -0.18f);
        }
      }
    }

    // Final fuzzy pairs (applied to current variants)
    static const PairRule kFinalRules[] = {
        {FK_FUZZY_IAN_IANG, "iang", "ian"},
        {FK_FUZZY_UAN_UANG, "uang", "uan"},
        {FK_FUZZY_AN_ANG, "ang", "an"},
        {FK_FUZZY_EN_ENG, "eng", "en"},
        {FK_FUZZY_IN_ING, "ing", "in"},
    };
    size_t base_n = out.size();
    for (size_t i = 0; i < base_n; ++i) {
      const std::string base = out[i].first;
      const float base_pen = out[i].second;
      for (const auto& r : kFinalRules) {
        if ((fuzzy_mask & r.bit) == 0u) continue;
        size_t la = std::strlen(r.a), lb = std::strlen(r.b);
        if (base.size() >= la && base.compare(base.size() - la, la, r.a) == 0) {
          addIfValid(base.substr(0, base.size() - la) + r.b, base_pen - 0.18f);
        } else if (base.size() >= lb && base.compare(base.size() - lb, lb, r.b) == 0) {
          addIfValid(base.substr(0, base.size() - lb) + r.a, base_pen - 0.18f);
        }
      }
    }
    return out;
  }

  // Decodes one Double-Pinyin 2-key pair (k1, k2) into a valid standard Pinyin syllable.
  std::string decodeDoublePinyinPair(uint32_t scheme, char k1, char k2) const {
    auto tryCombine = [&](const std::string& init, const std::vector<const char*>& finals) -> std::string {
      for (const char* f : finals) {
        std::string s = init + f;
        if (isValidSyllable(s)) return s;
      }
      return {};
    };

    // 1. Zero-initial rules
    if (scheme == FK_PINYIN_XIAOHE || scheme == FK_PINYIN_ZIRANMA) {
      // Standard Xiaohe/Ziranma zero-initial: aa->a, ee->e, oo->o; 2-letter a/e/o words directly (an,ai,ao,en,er,ou)
      if ((k1 == 'a' || k1 == 'e' || k1 == 'o')) {
        if (k1 == k2) {
          std::string single(1, k1);
          if (isValidSyllable(single)) return single;
        }
        std::string two;
        two.push_back(k1);
        two.push_back(k2);
        if (isValidSyllable(two)) return two;
        // 3-letter zero-initial: a+h -> ang, e+g -> eng
        if (k1 == 'a' && k2 == 'h') return "ang";
        if (k1 == 'e' && k2 == 'g') return "eng";
      }
    } else if (scheme == FK_PINYIN_MSPY || scheme == FK_PINYIN_GUOBIAO) {
      if (k1 == 'o') {
        auto zfinals = mapFinalKey(scheme, k2);
        std::string z = tryCombine("", zfinals);
        if (!z.empty()) return z;
        if (k2 == 'o') return "o";
      }
    }

    // 2. Initial + Final
    std::string init;
    if (scheme == FK_PINYIN_GUOBIAO) {
      if (k1 == 'a') init = "zh";
      else if (k1 == 'e') init = "ch";
      else if (k1 == 'v') init = "sh";
      else if (k1 >= 'a' && k1 <= 'z') init.assign(1, k1);
    } else {
      // Xiaohe, Ziranma, MSPY all share: u=sh, i=ch, v=zh
      if (k1 == 'u') init = "sh";
      else if (k1 == 'i') init = "ch";
      else if (k1 == 'v') init = "zh";
      else if (k1 >= 'a' && k1 <= 'z') init.assign(1, k1);
    }
    if (init.empty()) return {};
    return tryCombine(init, mapFinalKey(scheme, k2));
  }

  static std::vector<const char*> mapFinalKey(uint32_t scheme, char k) {
    switch (scheme) {
      case FK_PINYIN_XIAOHE:
        switch (k) {
          case 'q': return {"iu"};
          case 'w': return {"ei"};
          case 'e': return {"e"};
          case 'r': return {"uan"};
          case 't': return {"ue", "ve"};
          case 'y': return {"un"};
          case 'u': return {"u"};
          case 'i': return {"i"};
          case 'o': return {"uo", "o"};
          case 'p': return {"ie"};
          case 'a': return {"a"};
          case 's': return {"ong", "iong"};
          case 'd': return {"ai"};
          case 'f': return {"en"};
          case 'g': return {"eng"};
          case 'h': return {"ang"};
          case 'j': return {"an"};
          case 'k': return {"ing", "uai"};
          case 'l': return {"iang", "uang"};
          case 'z': return {"ou"};
          case 'x': return {"ia", "ua"};
          case 'c': return {"ao"};
          case 'v': return {"ui", "v"};
          case 'b': return {"in"};
          case 'n': return {"iao"};
          case 'm': return {"ian"};
          default: return {};
        }
      case FK_PINYIN_ZIRANMA:
        switch (k) {
          case 'q': return {"iu"};
          case 'w': return {"ia", "ua"};
          case 'e': return {"e"};
          case 'r': return {"uan", "er"};
          case 't': return {"ue", "ve"};
          case 'y': return {"ing", "uai"};
          case 'u': return {"u"};
          case 'i': return {"i"};
          case 'o': return {"uo", "o"};
          case 'p': return {"un"};
          case 'a': return {"a"};
          case 's': return {"ong", "iong"};
          case 'd': return {"iang", "uang"};
          case 'f': return {"en"};
          case 'g': return {"eng"};
          case 'h': return {"ang"};
          case 'j': return {"an"};
          case 'k': return {"ao"};
          case 'l': return {"ai"};
          case 'z': return {"ei"};
          case 'x': return {"ie"};
          case 'c': return {"iao"};
          case 'v': return {"ui", "v"};
          case 'b': return {"ou"};
          case 'n': return {"in"};
          case 'm': return {"ian"};
          default: return {};
        }
      case FK_PINYIN_MSPY:
        switch (k) {
          case 'q': return {"iu"};
          case 'w': return {"ia", "ua"};
          case 'e': return {"e"};
          case 'r': return {"uan", "er"};
          case 't': return {"ue"};
          case 'y': return {"uai", "v"};
          case 'u': return {"u"};
          case 'i': return {"i"};
          case 'o': return {"uo", "o"};
          case 'p': return {"un"};
          case 'a': return {"a"};
          case 's': return {"ong", "iong"};
          case 'd': return {"iang", "uang"};
          case 'f': return {"en"};
          case 'g': return {"eng"};
          case 'h': return {"ang"};
          case 'j': return {"an"};
          case 'k': return {"ao"};
          case 'l': return {"ai"};
          case ';': return {"ing"};
          case 'z': return {"ei"};
          case 'x': return {"ie"};
          case 'c': return {"iao"};
          case 'v': return {"ui", "ve"};
          case 'b': return {"ou"};
          case 'n': return {"in"};
          case 'm': return {"ian"};
          default: return {};
        }
      case FK_PINYIN_GUOBIAO:
        switch (k) {
          case 'q': return {"ei"};
          case 'w': return {"ian"};
          case 'e': return {"e"};
          case 'r': return {"iu", "er"};
          case 't': return {"iang", "uang"};
          case 'y': return {"ing"};
          case 'u': return {"u"};
          case 'i': return {"i"};
          case 'o': return {"uo", "o"};
          case 'p': return {"uan"};
          case 'a': return {"a"};
          case 's': return {"ong", "iong"};
          case 'd': return {"ia", "ua"};
          case 'f': return {"en"};
          case 'g': return {"eng"};
          case 'h': return {"ang"};
          case 'j': return {"an"};
          case 'k': return {"ao"};
          case 'l': return {"ai"};
          case 'z': return {"iao"};
          case 'x': return {"ie"};
          case 'c': return {"in", "uai"};
          case 'v': return {"v", "ue", "ve"};
          case 'b': return {"ou"};
          case 'n': return {"un"};
          case 'm': return {"ui"};
          default: return {};
        }
      default:
        return {};
    }
  }

  DecodeResult decode(const std::string& raw_input, uint32_t scheme, uint32_t fuzzy_mask) const {
    DecodeResult res;
    if (!hdr_ || raw_input.empty()) return res;

    std::string lower;
    lower.reserve(raw_input.size());
    for (char ch : raw_input) {
      char c = static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));
      if ((c >= 'a' && c <= 'z') || c == '\'' || (scheme == FK_PINYIN_MSPY && c == ';')) {
        lower.push_back(c);
      } else {
        return res;
      }
    }
    if (lower.empty()) return res;

    // 1. Convert Double-Pinyin pairs into syllables if scheme != FULL
    if (scheme != FK_PINYIN_FULL) {
      std::string stripped;
      for (char c : lower) {
        if (c != '\'') stripped.push_back(c);
      }
      if (stripped.empty()) return res;
      std::vector<std::string> syls;
      std::string trailing;
      size_t i = 0;
      while (i + 1 < stripped.size()) {
        std::string s = decodeDoublePinyinPair(scheme, stripped[i], stripped[i + 1]);
        if (s.empty()) break;
        syls.push_back(std::move(s));
        i += 2;
      }
      if (i < stripped.size()) {
        trailing = stripped.substr(i);
      }
      if (!syls.empty()) {
        decodeSyllableSequence(syls, trailing, fuzzy_mask, scheme, &res);
      }
      // Also allow 2..8 key initial shorthand fallback when pair decode failed on partial input
      if (res.candidates.empty() && stripped.size() >= 2 && stripped.size() <= 8) {
        appendShorthandCandidates(stripped, &res);
      }
      return res;
    }

    // 2. Full Pinyin: DP segmentation over characters (with explicit apostrophe boundaries)
    decodeFullPinyinDP(lower, fuzzy_mask, &res);
    return res;
  }

 private:
  void appendShorthandCandidates(const std::string& initials, DecodeResult* res) const {
    if (initials.size() < 2 || initials.size() > 8) return;
    Hit hits[12];
    size_t n = lookupRawKey("s:" + initials, hits, 12);
    std::unordered_set<std::string> seen;
    for (const auto& c : res->candidates) seen.insert(c.first);
    for (size_t i = 0; i < n; ++i) {
      std::string p(hits[i].phrase);
      if (seen.insert(p).second) {
        res->candidates.emplace_back(std::move(p), hits[i].score - 0.4f);
      }
    }
  }

  // Runs Viterbi phrase decoding on an explicit sequence of Pinyin syllables (plus optional trailing prefix)
  void decodeSyllableSequence(const std::vector<std::string>& syls, const std::string& trailing,
                              uint32_t fuzzy_mask, uint32_t scheme, DecodeResult* res) const {
    const size_t n = syls.size();
    if (n == 0) return;

    // Build segmented preview string
    for (size_t i = 0; i < n; ++i) {
      if (i > 0) res->segmented_pinyin.push_back('\'');
      res->segmented_pinyin += syls[i];
    }
    if (!trailing.empty()) {
      res->segmented_pinyin.push_back('\'');
      res->segmented_pinyin += trailing;
    }

    // Precompute fuzzy variants per syllable
    std::vector<std::vector<std::pair<std::string, float>>> fvars(n);
    for (size_t i = 0; i < n; ++i) {
      fvars[i] = expandFuzzySyllable(syls[i], fuzzy_mask);
    }

    // Viterbi DP over syllable positions [0..n]
    struct DpNode {
      float score = -1e9f;
      std::string text;
      bool has_multi = false;
      bool valid = false;
    };
    std::vector<DpNode> dp(n + 1);
    dp[0].score = 0.0f;
    dp[0].valid = true;

    auto querySpanBest = [&](size_t l, size_t r, Hit* out, size_t max_out, float* out_pen) -> size_t {
      // Try exact joined key first (0 penalty)
      std::string exact_key = "f:";
      for (size_t k = l; k < r; ++k) {
        if (k > l) exact_key.push_back('-');
        exact_key += syls[k];
      }
      size_t cnt = lookupRawKey(exact_key, out, max_out);
      if (cnt > 0) {
        *out_pen = 0.0f;
        return cnt;
      }
      // If fuzzy enabled and span <= 4, try single-syllable fuzzy substitutions
      if (fuzzy_mask != 0u && (r - l) <= 4) {
        for (size_t pos = l; pos < r; ++pos) {
          for (size_t vi = 1; vi < fvars[pos].size(); ++vi) {
            std::string fk = "f:";
            for (size_t k = l; k < r; ++k) {
              if (k > l) fk.push_back('-');
              fk += (k == pos) ? fvars[pos][vi].first : syls[k];
            }
            cnt = lookupRawKey(fk, out, max_out);
            if (cnt > 0) {
              *out_pen = fvars[pos][vi].second;
              return cnt;
            }
          }
        }
      }
      return 0;
    };

    for (size_t i = 0; i < n; ++i) {
      if (!dp[i].valid) continue;
      size_t max_r = std::min<size_t>(n, i + 6);
      for (size_t r = i + 1; r <= max_r; ++r) {
        Hit hits[1];
        float pen = 0.0f;
        if (querySpanBest(i, r, hits, 1, &pen) > 0) {
          // Slight multi-char phrase bonus to prefer whole words over isolated 1-char splits
          float multi_bonus = (r - i >= 2) ? (0.35f * static_cast<float>(r - i - 1)) : 0.0f;
          float cand_score = dp[i].score + hits[0].score + pen + multi_bonus;
          if (!dp[r].valid || cand_score > dp[r].score) {
            dp[r].valid = true;
            dp[r].score = cand_score;
            dp[r].text = dp[i].text + std::string(hits[0].phrase);
            dp[r].has_multi = dp[i].has_multi || (r - i >= 2);
          }
        }
      }
    }

    std::unordered_set<std::string> seen;
    auto pushCand = [&](const std::string& t, float sc) {
      if (t.empty() || res->candidates.size() >= 28) return;
      if (seen.insert(t).second) {
        res->candidates.emplace_back(t, sc);
      }
    };

    // If trailing single letter exists (e.g. "zhongg" or Double-Pinyin "vsu" = zhong + sh),
    // map Double-Pinyin initial keys to their true Pinyin initial before shorthand lookup!
    if (trailing.size() == 1 && n >= 1 && n + 1 <= 8) {
      char trail_init = trailing[0];
      if (scheme == FK_PINYIN_XIAOHE || scheme == FK_PINYIN_ZIRANMA || scheme == FK_PINYIN_MSPY) {
        if (trail_init == 'u') trail_init = 's';       // sh
        else if (trail_init == 'i') trail_init = 'c';  // ch
        else if (trail_init == 'v') trail_init = 'z';  // zh
      } else if (scheme == FK_PINYIN_GUOBIAO) {
        if (trail_init == 'a') trail_init = 'z';       // zh
        else if (trail_init == 'e') trail_init = 'c';  // ch
        else if (trail_init == 'v') trail_init = 's';  // sh
      }
      std::string inits;
      for (const auto& s : syls) inits.push_back(s[0]);
      inits.push_back(trail_init);
      Hit sh[8];
      size_t sn = lookupRawKey("s:" + inits, sh, 8);
      for (size_t i = 0; i < sn; ++i) {
        pushCand(std::string(sh[i].phrase), sh[i].score);
      }
    }

    if (dp[n].valid) {
      res->has_valid_full = trailing.empty();
      res->best_sentence = dp[n].text;
      res->best_score = dp[n].score;
      res->has_multichar = dp[n].has_multi;
      pushCand(dp[n].text, dp[n].score);

      // Direct full-span alternatives (e.g. nihao -> 你好, 擬好, ...)
      if (n <= 6) {
        Hit full_hits[10];
        float pen = 0.0f;
        size_t fn = querySpanBest(0, n, full_hits, 10, &pen);
        for (size_t i = 0; i < fn; ++i) {
          pushCand(std::string(full_hits[i].phrase), full_hits[i].score + pen);
        }
      }

      // Prefix phrase alternatives (length n-1 .. 2) + single-char alternatives for syllable 0
      for (size_t len = (n >= 2 ? std::min<size_t>(n - 1, 4) : 0); len >= 2; --len) {
        Hit ph[4];
        float pen = 0.0f;
        size_t pn = querySpanBest(0, len, ph, 4, &pen);
        for (size_t i = 0; i < pn; ++i) {
          pushCand(std::string(ph[i].phrase), ph[i].score + pen - 1.0f);
        }
      }

      // Single-character candidates for syllable 0 (essential for homophone selection!)
      Hit s0[24];
      size_t s0n = 0;
      for (const auto& fv : fvars[0]) {
        s0n = lookupRawKey("f:" + fv.first, s0, 24);
        for (size_t i = 0; i < s0n; ++i) {
          pushCand(std::string(s0[i].phrase), s0[i].score + fv.second - (n > 1 ? 2.0f : 0.0f));
        }
      }
    }
  }

  void decodeFullPinyinDP(const std::string& lower, uint32_t fuzzy_mask, DecodeResult* res) const {
    // Split by explicit apostrophe separators first
    const size_t L = lower.size();
    struct CharDp {
      float score = -1e9f;
      int prev = -1;
      std::string syl;
      bool valid = false;
    };
    std::vector<CharDp> cdp(L + 1);
    cdp[0].score = 0.0f;
    cdp[0].valid = true;

    for (size_t i = 0; i < L; ++i) {
      if (!cdp[i].valid) continue;
      if (lower[i] == '\'') {
        if (!cdp[i + 1].valid || cdp[i].score > cdp[i + 1].score) {
          cdp[i + 1].valid = true;
          cdp[i + 1].score = cdp[i].score;
          cdp[i + 1].prev = static_cast<int>(i);
          cdp[i + 1].syl.clear();
        }
        continue;
      }
      for (size_t len = 1; len <= 6 && i + len <= L; ++len) {
        if (lower[i + len - 1] == '\'') break;
        std::string sub = lower.substr(i, len);
        // Normalize official Hanyu Pinyin "lue"/"nue" to dictionary key "lve"/"nve" (略/虐)
        if (sub == "lue") sub = "lve";
        else if (sub == "nue") sub = "nve";
        Hit h[1];
        if (lookupRawKey("f:" + sub, h, 1) > 0) {
          // Prefer longer valid syllables (e.g. "zhong" over "zho"+"ng") while respecting unigram freq
          float sc = cdp[i].score + h[0].score + static_cast<float>(len) * 0.45f;
          if (!cdp[i + len].valid || sc > cdp[i + len].score) {
            cdp[i + len].valid = true;
            cdp[i + len].score = sc;
            cdp[i + len].prev = static_cast<int>(i);
            cdp[i + len].syl = std::move(sub);
          }
        }
      }
    }

    // Find farthest reachable position
    size_t best_pos = L;
    while (best_pos > 0 && !cdp[best_pos].valid) --best_pos;

    std::vector<std::string> syls;
    if (best_pos > 0) {
      int cur = static_cast<int>(best_pos);
      while (cur > 0) {
        if (!cdp[cur].syl.empty()) {
          syls.push_back(cdp[cur].syl);
        }
        cur = cdp[cur].prev;
      }
      std::reverse(syls.begin(), syls.end());
    }

    std::string trailing;
    if (best_pos < L) {
      for (size_t k = best_pos; k < L; ++k) {
        if (lower[k] != '\'') trailing.push_back(lower[k]);
      }
    }

    if (!syls.empty()) {
      decodeSyllableSequence(syls, trailing, fuzzy_mask, FK_PINYIN_FULL, res);
    }

    // Also check pure-letter Pinyin initial shorthand (e.g. "nh" -> 你好, "zg" -> 中國, "nsbs" -> 你是不是)
    std::string alpha_only;
    for (char c : lower) {
      if (c >= 'a' && c <= 'z') alpha_only.push_back(c);
    }
    if (alpha_only.size() >= 2 && alpha_only.size() <= 8) {
      // If full DP didn't cover the entire string OR had no multi-char phrase, prioritize shorthand!
      if (!res->has_valid_full || !res->has_multichar) {
        Hit sh[12];
        size_t sn = lookupRawKey("s:" + alpha_only, sh, 12);
        if (sn > 0) {
          std::vector<std::pair<std::string, float>> merged;
          std::unordered_set<std::string> seen;
          // If full DP failed (e.g. "zg", "nh", "tw", "sm"), shorthand leads #1!
          if (!res->has_valid_full) {
            for (size_t i = 0; i < sn; ++i) {
              std::string p(sh[i].phrase);
              if (seen.insert(p).second) merged.emplace_back(std::move(p), sh[i].score);
            }
            for (const auto& c : res->candidates) {
              if (seen.insert(c.first).second) merged.push_back(c);
            }
          } else {
            for (const auto& c : res->candidates) {
              if (seen.insert(c.first).second) merged.push_back(c);
            }
            for (size_t i = 0; i < sn; ++i) {
              std::string p(sh[i].phrase);
              if (seen.insert(p).second) merged.emplace_back(std::move(p), sh[i].score - 0.5f);
            }
          }
          res->candidates = std::move(merged);
          if (res->segmented_pinyin.empty()) res->segmented_pinyin = alpha_only;
        }
      }
    }
  }

  ReadOnlyMappedFile mapped_;
  const FkDictHeader* hdr_ = nullptr;
  const KeyEntry* keys_ = nullptr;
  uint32_t key_count_ = 0;
  const Posting* postings_ = nullptr;
  uint32_t posting_count_ = 0;
  const char* strpool_ = nullptr;
  uint32_t strpool_size_ = 0;
};

}  // namespace keyboard_wander

#endif  // KEYBOARD_WANDER_PINYIN_ENGINE_HPP_
