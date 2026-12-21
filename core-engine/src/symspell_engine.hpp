#ifndef KEYBOARD_WANDER_SYMSPELL_ENGINE_HPP_
#define KEYBOARD_WANDER_SYMSPELL_ENGINE_HPP_

#include <algorithm>
#include <array>
#include <cctype>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <string_view>

#include "fkdict_reader.hpp"
#include "mapped_file.hpp"

namespace keyboard_wander {

// Clean MIT C++20 flat read-only mmap SymSpell (maxEditDistance = 1).
// Zero heap allocations per query, 0 KB private dirty RAM for dictionary data.
// Supports exact match, single deletion/insertion/substitution, AND adjacent transposition (OSA DL <= 1).
class SymSpellMmapEngine {
 public:
  static constexpr size_t kMaxWordLen = 24;

  struct Suggestion {
    std::string_view word;
    uint8_t distance;
    uint16_t log_freq_x100;
    uint32_t word_id;
  };

#pragma pack(push, 1)
  struct WordEntry {
    uint32_t str_offset;
    uint16_t str_len;
    uint16_t log_freq_x100;
  };

  struct HashEntry {
    uint64_t hash;
    uint32_t posting_start;
    uint16_t posting_count;
    uint16_t reserved;
  };
#pragma pack(pop)

  static_assert(sizeof(WordEntry) == 8);
  static_assert(sizeof(HashEntry) == 16);

  bool load(ReadOnlyMappedFile&& mapped) {
    close();
    if (!mapped.isOpen()) return false;
    const FkDictHeader* hdr = nullptr;
    if (!validateFkDictHeader(mapped.bytes(), mapped.length(), kFkDictKindSymSpellEn, &hdr)) {
      return false;
    }
    uint64_t t0_end = static_cast<uint64_t>(hdr->table0_offset) +
                      static_cast<uint64_t>(hdr->table0_count) * sizeof(WordEntry);
    uint64_t t1_end = static_cast<uint64_t>(hdr->table1_offset) +
                      static_cast<uint64_t>(hdr->table1_count) * sizeof(HashEntry);
    uint64_t t2_end = static_cast<uint64_t>(hdr->table2_offset) +
                      static_cast<uint64_t>(hdr->table2_count) * sizeof(uint32_t);
    if (t0_end > mapped.length() || t1_end > mapped.length() || t2_end > mapped.length()) {
      return false;
    }
    mapped_ = std::move(mapped);
    hdr_ = hdr;
    words_ = reinterpret_cast<const WordEntry*>(mapped_.bytes() + hdr->table0_offset);
    word_count_ = hdr->table0_count;
    hashes_ = reinterpret_cast<const HashEntry*>(mapped_.bytes() + hdr->table1_offset);
    hash_count_ = hdr->table1_count;
    postings_bytes_ = mapped_.bytes() + hdr->table2_offset;
    posting_count_ = hdr->table2_count;
    strpool_ = mapped_.chars() + hdr->strpool_offset;
    strpool_size_ = hdr->strpool_size;
    return true;
  }

  void close() {
    mapped_.close();
    hdr_ = nullptr;
    words_ = nullptr;
    word_count_ = 0;
    hashes_ = nullptr;
    hash_count_ = 0;
    postings_bytes_ = nullptr;
    posting_count_ = 0;
    strpool_ = nullptr;
    strpool_size_ = 0;
  }

  bool isLoaded() const { return hdr_ != nullptr; }
  size_t mappedBytes() const { return mapped_.length(); }

  // Optimal String Alignment (Damerau-Levenshtein) <= 1 fast check.
  // Returns 0 (exact), 1 (1 edit or 1 adjacent swap), or 2 (> 1).
  static uint8_t osaDistanceAtMost1(std::string_view a, std::string_view b) {
    size_t la = a.size();
    size_t lb = b.size();
    if (la == lb) {
      size_t diff1 = la;
      size_t diff2 = la;
      for (size_t i = 0; i < la; ++i) {
        if (a[i] != b[i]) {
          if (diff1 == la) {
            diff1 = i;
          } else if (diff2 == la) {
            diff2 = i;
          } else {
            return 2;
          }
        }
      }
      if (diff1 == la) return 0;
      if (diff2 == la) return 1;  // single substitution
      // Adjacent transposition check
      if (diff2 == diff1 + 1 && a[diff1] == b[diff2] && a[diff2] == b[diff1]) {
        return 1;
      }
      return 2;
    }
    if (la + 1 == lb) {
      return isOneDeletion(b, a) ? 1 : 2;
    }
    if (lb + 1 == la) {
      return isOneDeletion(a, b) ? 1 : 2;
    }
    return 2;
  }

  // Zero-heap lookup returning top suggestions sorted by (distance ASC, word_id ASC / freq DESC).
  size_t lookup(std::string_view raw_input, Suggestion* out, size_t max_out) const {
    if (!hdr_ || !out || max_out == 0) return 0;
    if (raw_input.size() < 2 || raw_input.size() > kMaxWordLen) return 0;

    char lower[kMaxWordLen];
    size_t n = raw_input.size();
    for (size_t i = 0; i < n; ++i) {
      unsigned char c = static_cast<unsigned char>(raw_input[i]);
      if (!std::isalpha(c)) return 0;
      lower[i] = static_cast<char>(std::tolower(c));
    }
    std::string_view q(lower, n);

    constexpr size_t kCap = 32;
    Suggestion buf[kCap];
    size_t buf_count = 0;

    auto considerHash = [&](uint64_t h) {
      const HashEntry* he = findHash(h);
      if (!he) return;
      uint64_t end64 = std::min<uint64_t>(
          static_cast<uint64_t>(he->posting_start) + he->posting_count, posting_count_);
      for (uint64_t i = he->posting_start; i < end64; ++i) {
        uint32_t wid = 0;
        std::memcpy(&wid, postings_bytes_ + i * sizeof(uint32_t), sizeof(uint32_t));
        if (wid >= word_count_) continue;
        // Deduplicate by word_id
        bool dup = false;
        for (size_t j = 0; j < buf_count; ++j) {
          if (buf[j].word_id == wid) {
            dup = true;
            break;
          }
        }
        if (dup) continue;
        const WordEntry& we = words_[wid];
        if (static_cast<uint64_t>(we.str_offset) + we.str_len > strpool_size_) continue;
        std::string_view cand(strpool_ + we.str_offset, we.str_len);
        uint8_t d = osaDistanceAtMost1(q, cand);
        if (d <= 1) {
          if (buf_count < kCap) {
            buf[buf_count++] = Suggestion{cand, d, we.log_freq_x100, wid};
          } else {
            // Replace worst if better
            size_t worst = 0;
            for (size_t j = 1; j < kCap; ++j) {
              if (isWorse(buf[j], buf[worst])) worst = j;
            }
            Suggestion s{cand, d, we.log_freq_x100, wid};
            if (isWorse(buf[worst], s)) {
              buf[worst] = s;
            }
          }
        }
      }
    };

    // 1. Exact query (finds exact matches AND words whose 1-delete equals query, i.e., 1-insertion)
    considerHash(fnv1a64(lower, n));

    // 2. Adjacent transpositions (catches "teh" -> "the", "meetign" -> "meeting")
    char tmp[kMaxWordLen];
    std::memcpy(tmp, lower, n);
    for (size_t i = 0; i + 1 < n; ++i) {
      if (tmp[i] != tmp[i + 1]) {
        std::swap(tmp[i], tmp[i + 1]);
        considerHash(fnv1a64(tmp, n));
        std::swap(tmp[i], tmp[i + 1]);
      }
    }

    // 3. 1-char deletes of query (catches 1-deletion AND 1-substitution against indexed 1-deletes)
    if (n >= 3) {
      for (size_t i = 0; i < n; ++i) {
        size_t pos = 0;
        for (size_t j = 0; j < n; ++j) {
          if (j != i) tmp[pos++] = lower[j];
        }
        considerHash(fnv1a64(tmp, n - 1));
      }
    }

    std::sort(buf, buf + buf_count, [](const Suggestion& x, const Suggestion& y) {
      if (x.distance != y.distance) return x.distance < y.distance;
      return x.word_id < y.word_id;
    });

    size_t to_copy = std::min(buf_count, max_out);
    for (size_t i = 0; i < to_copy; ++i) {
      out[i] = buf[i];
    }
    return to_copy;
  }

  // Zero-heap 2D spatial neighbor-key exact fallback when normal lookup has no exact hit.
  // Inspects only keystrokes flagged with valid normalized [0,1] touch coordinates, substitutes
  // a single drifted QWERTY letter with an adjacent key, and verifies exact dictionary membership.
  size_t lookupSpatialNeighbor(std::string_view raw_input, const float* norm_xs,
                               const float* norm_ys, const uint8_t* has_coords,
                               Suggestion* out, size_t max_out) const {
    if (!hdr_ || !norm_xs || !norm_ys || !has_coords || !out || max_out == 0) return 0;
    const size_t n = raw_input.size();
    if (n < 3 || n > kMaxWordLen) return 0;

    char lower[kMaxWordLen];
    for (size_t i = 0; i < n; ++i) {
      unsigned char c = static_cast<unsigned char>(raw_input[i]);
      if (!std::isalpha(c)) return 0;
      lower[i] = static_cast<char>(std::tolower(c));
    }

    static constexpr float kKeyX[26] = {
        /* a */ 0.10f, /* b */ 0.60f, /* c */ 0.40f, /* d */ 0.30f, /* e */ 0.25f,
        /* f */ 0.40f, /* g */ 0.50f, /* h */ 0.60f, /* i */ 0.75f, /* j */ 0.70f,
        /* k */ 0.80f, /* l */ 0.90f, /* m */ 0.80f, /* n */ 0.70f, /* o */ 0.85f,
        /* p */ 0.95f, /* q */ 0.05f, /* r */ 0.35f, /* s */ 0.20f, /* t */ 0.45f,
        /* u */ 0.65f, /* v */ 0.50f, /* w */ 0.15f, /* x */ 0.30f, /* y */ 0.55f,
        /* z */ 0.20f,
    };
    static constexpr float kKeyY[26] = {
        /* a */ 0.50f, /* b */ 0.83f, /* c */ 0.83f, /* d */ 0.50f, /* e */ 0.17f,
        /* f */ 0.50f, /* g */ 0.50f, /* h */ 0.50f, /* i */ 0.17f, /* j */ 0.50f,
        /* k */ 0.50f, /* l */ 0.50f, /* m */ 0.83f, /* n */ 0.83f, /* o */ 0.17f,
        /* p */ 0.17f, /* q */ 0.17f, /* r */ 0.17f, /* s */ 0.50f, /* t */ 0.17f,
        /* u */ 0.17f, /* v */ 0.83f, /* w */ 0.17f, /* x */ 0.83f, /* y */ 0.17f,
        /* z */ 0.83f,
    };

    auto keyDistSq = [&](int letterIdx, float x, float y) -> float {
      float dx = (kKeyX[letterIdx] - x) * 10.0f;
      float dy = (kKeyY[letterIdx] - y) * 3.5f;
      return dx * dx + dy * dy;
    };

    struct RankedHit {
      Suggestion sug;
      float spatial_delta;  // lower is stronger evidence toward alt key
    };
    constexpr size_t kCap = 12;
    RankedHit hits[kCap];
    size_t hit_count = 0;

    auto findExactWord = [&](std::string_view cand, Suggestion* dst) -> bool {
      const HashEntry* he = findHash(fnv1a64(cand.data(), cand.size()));
      if (!he) return false;
      uint64_t end64 = std::min<uint64_t>(
          static_cast<uint64_t>(he->posting_start) + he->posting_count, posting_count_);
      for (uint64_t k = he->posting_start; k < end64; ++k) {
        uint32_t wid = 0;
        std::memcpy(&wid, postings_bytes_ + k * sizeof(uint32_t), sizeof(uint32_t));
        if (wid >= word_count_) continue;
        const WordEntry& we = words_[wid];
        if (we.str_len != cand.size()) continue;
        if (static_cast<uint64_t>(we.str_offset) + we.str_len > strpool_size_) continue;
        std::string_view w(strpool_ + we.str_offset, we.str_len);
        if (w == cand) {
          *dst = Suggestion{w, 1, we.log_freq_x100, wid};
          return true;
        }
      }
      return false;
    };

    for (size_t i = 0; i < n; ++i) {
      if (!has_coords[i]) continue;
      float tx = norm_xs[i];
      float ty = norm_ys[i];
      if (!(tx >= 0.0f && tx <= 1.0f && ty >= 0.0f && ty <= 1.0f)) continue;
      int cur = lower[i] - 'a';
      if (cur < 0 || cur >= 26) continue;
      float cur_d_sq = keyDistSq(cur, tx, ty);
      char saved = lower[i];
      for (int alt = 0; alt < 26; ++alt) {
        if (alt == cur) continue;
        float alt_d_sq = keyDistSq(alt, tx, ty);
        if (alt_d_sq > 0.90f * 0.90f || alt_d_sq >= cur_d_sq * 1.60f) continue;
        lower[i] = static_cast<char>('a' + alt);
        Suggestion s{};
        if (!findExactWord(std::string_view(lower, n), &s)) continue;
        float delta = alt_d_sq - cur_d_sq;
        bool dup = false;
        for (size_t j = 0; j < hit_count; ++j) {
          if (hits[j].sug.word_id == s.word_id) {
            if (delta < hits[j].spatial_delta) hits[j].spatial_delta = delta;
            dup = true;
            break;
          }
        }
        if (!dup) {
          if (hit_count < kCap) {
            hits[hit_count++] = RankedHit{s, delta};
          } else {
            size_t worst = 0;
            for (size_t j = 1; j < kCap; ++j) {
              if (hits[j].spatial_delta > hits[worst].spatial_delta) worst = j;
            }
            if (delta < hits[worst].spatial_delta) hits[worst] = RankedHit{s, delta};
          }
        }
      }
      lower[i] = saved;
    }

    std::sort(hits, hits + hit_count, [](const RankedHit& a, const RankedHit& b) {
      if (std::fabs(a.spatial_delta - b.spatial_delta) > 1e-4f) {
        return a.spatial_delta < b.spatial_delta;
      }
      return a.sug.word_id < b.sug.word_id;
    });
    size_t to_copy = std::min(hit_count, max_out);
    for (size_t i = 0; i < to_copy; ++i) out[i] = hits[i].sug;
    return to_copy;
  }

  // Zero-heap offline QWERTY glide/swipe word decoder over mmap'd fk_symspell_en.fkdict.
  // xs/ys are normalized [0..1] coordinates relative to the 3-row QWERTY letter grid.
  // sensitivity: 0 = precise (tighter radius), 1 = standard, 2 = sensitive (wider tolerance).
  size_t decodeGlide(const float* xs, const float* ys, size_t point_count,
                     uint32_t sensitivity, Suggestion* out, size_t max_out) const {
    if (!hdr_ || !xs || !ys || point_count < 2 || !out || max_out == 0) return 0;

    // Normalized QWERTY key centers on 3-row letter grid (matching LayoutSpec proportions)
    static constexpr float kKeyX[26] = {
        /* a */ 0.10f, /* b */ 0.60f, /* c */ 0.40f, /* d */ 0.30f, /* e */ 0.25f,
        /* f */ 0.40f, /* g */ 0.50f, /* h */ 0.60f, /* i */ 0.75f, /* j */ 0.70f,
        /* k */ 0.80f, /* l */ 0.90f, /* m */ 0.80f, /* n */ 0.70f, /* o */ 0.85f,
        /* p */ 0.95f, /* q */ 0.05f, /* r */ 0.35f, /* s */ 0.20f, /* t */ 0.45f,
        /* u */ 0.65f, /* v */ 0.50f, /* w */ 0.15f, /* x */ 0.30f, /* y */ 0.55f,
        /* z */ 0.20f,
    };
    static constexpr float kKeyY[26] = {
        /* a */ 0.50f, /* b */ 0.83f, /* c */ 0.83f, /* d */ 0.50f, /* e */ 0.17f,
        /* f */ 0.50f, /* g */ 0.50f, /* h */ 0.50f, /* i */ 0.17f, /* j */ 0.50f,
        /* k */ 0.50f, /* l */ 0.50f, /* m */ 0.83f, /* n */ 0.83f, /* o */ 0.17f,
        /* p */ 0.17f, /* q */ 0.17f, /* r */ 0.17f, /* s */ 0.50f, /* t */ 0.17f,
        /* u */ 0.17f, /* v */ 0.83f, /* w */ 0.17f, /* x */ 0.83f, /* y */ 0.17f,
        /* z */ 0.83f,
    };

    // Downsample raw touch path to at most 48 evenly spaced points (zero heap alloc)
    constexpr size_t kMaxPts = 48;
    float px[kMaxPts];
    float py[kMaxPts];
    size_t npts = 0;
    if (point_count <= kMaxPts) {
      for (size_t i = 0; i < point_count; ++i) {
        px[i] = std::clamp(xs[i], 0.0f, 1.0f);
        py[i] = std::clamp(ys[i], 0.0f, 1.0f);
      }
      npts = point_count;
    } else {
      for (size_t i = 0; i < kMaxPts; ++i) {
        size_t idx = (i * (point_count - 1)) / (kMaxPts - 1);
        px[i] = std::clamp(xs[idx], 0.0f, 1.0f);
        py[i] = std::clamp(ys[idx], 0.0f, 1.0f);
      }
      npts = kMaxPts;
    }

    // Weight Y slightly less than X? No, rows are taller in aspect ratio; keep isotropic in normalized
    // key-width units (X spans 10 keys, Y spans 3 rows -> scale Y by 0.35 so 1 key-row ~= 1.15 key-width).
    auto keyDistSq = [&](int letterIdx, float x, float y) -> float {
      float dx = (kKeyX[letterIdx] - x) * 10.0f;
      float dy = (kKeyY[letterIdx] - y) * 3.5f;
      return dx * dx + dy * dy;
    };

    // Compute total gesture path length in key-width units
    float total_len = 0.0f;
    for (size_t i = 1; i < npts; ++i) {
      float dx = (px[i] - px[i - 1]) * 10.0f;
      float dy = (py[i] - py[i - 1]) * 3.5f;
      total_len += std::sqrt(dx * dx + dy * dy);
    }
    if (total_len < 0.55f) return 0;

    // Sensitivity tuning: tolerance in key-width units
    const float end_tol_sq = (sensitivity == 0u) ? (1.25f * 1.25f)
                             : (sensitivity == 2u) ? (1.85f * 1.85f)
                                                   : (1.55f * 1.55f);
    const float mid_tol_sq = (sensitivity == 0u) ? (1.60f * 1.60f)
                             : (sensitivity == 2u) ? (2.35f * 2.35f)
                                                   : (1.95f * 1.95f);

    // Precompute start/end eligibility bitmasks over 'a'..'z' (O(26) -> ultra-fast O(1) word reject)
    uint32_t start_mask = 0u;
    uint32_t end_mask = 0u;
    float start_dist_sq[26];
    float end_dist_sq[26];
    for (int c = 0; c < 26; ++c) {
      start_dist_sq[c] = keyDistSq(c, px[0], py[0]);
      end_dist_sq[c] = keyDistSq(c, px[npts - 1], py[npts - 1]);
      if (start_dist_sq[c] <= end_tol_sq) start_mask |= (1u << c);
      if (end_dist_sq[c] <= end_tol_sq) end_mask |= (1u << c);
    }
    if (start_mask == 0u || end_mask == 0u) return 0;

    // Also identify salient corner/inflection points along path so short words don't hijack long paths
    size_t corner_idx[12];
    size_t corner_count = 0;
    for (size_t i = 2; i + 2 < npts && corner_count < 12; ++i) {
      float vx1 = (px[i] - px[i - 2]) * 10.0f;
      float vy1 = (py[i] - py[i - 2]) * 3.5f;
      float vx2 = (px[i + 2] - px[i]) * 10.0f;
      float vy2 = (py[i + 2] - py[i]) * 3.5f;
      float m1 = std::sqrt(vx1 * vx1 + vy1 * vy1);
      float m2 = std::sqrt(vx2 * vx2 + vy2 * vy2);
      if (m1 > 0.35f && m2 > 0.35f) {
        float cos_a = (vx1 * vx2 + vy1 * vy2) / (m1 * m2);
        if (cos_a < 0.35f) {
          if (corner_count == 0 || i - corner_idx[corner_count - 1] >= 3) {
            corner_idx[corner_count++] = i;
          }
        }
      }
    }

    struct ScoredCand {
      Suggestion sug;
      float score;
    };
    constexpr size_t kTopCap = 12;
    ScoredCand top[kTopCap];
    size_t top_count = 0;

    const uint32_t scan_limit = std::min<uint32_t>(word_count_, 25000u);
    for (uint32_t wid = 0; wid < scan_limit; ++wid) {
      const WordEntry& we = words_[wid];
      if (we.str_len < 2 || we.str_len > 18) continue;
      if (static_cast<uint64_t>(we.str_offset) + we.str_len > strpool_size_) continue;
      const char* s = strpool_ + we.str_offset;
      int first_c = static_cast<unsigned char>(s[0]) - 'a';
      int last_c = static_cast<unsigned char>(s[we.str_len - 1]) - 'a';
      if (first_c < 0 || first_c >= 26 || last_c < 0 || last_c >= 26) continue;
      if ((start_mask & (1u << first_c)) == 0u) continue;
      if ((end_mask & (1u << last_c)) == 0u) continue;

      // Collapse consecutive duplicate letters in word (e.g. "hello" -> "helo") for path matching
      int uniq_letters[18];
      size_t ulen = 0;
      bool valid_alpha = true;
      for (uint16_t k = 0; k < we.str_len; ++k) {
        int c = static_cast<unsigned char>(s[k]) - 'a';
        if (c < 0 || c >= 26) {
          valid_alpha = false;
          break;
        }
        if (ulen == 0 || uniq_letters[ulen - 1] != c) {
          uniq_letters[ulen++] = c;
        }
      }
      if (!valid_alpha || ulen < 2) continue;

      // Monotonic alignment of intermediate letters along path points [0..npts-1]
      float err_sum = std::sqrt(start_dist_sq[first_c]) * 1.4f +
                      std::sqrt(end_dist_sq[last_c]) * 1.4f;
      size_t cursor = 0;
      bool failed = false;
      float word_path_len = 0.0f;
      for (size_t u = 1; u < ulen; ++u) {
        float dx = (kKeyX[uniq_letters[u]] - kKeyX[uniq_letters[u - 1]]) * 10.0f;
        float dy = (kKeyY[uniq_letters[u]] - kKeyY[uniq_letters[u - 1]]) * 3.5f;
        word_path_len += std::sqrt(dx * dx + dy * dy);
      }

      // Reject wild length mismatches (e.g. 2-letter word on huge multi-turn swipe)
      if (word_path_len < total_len * 0.42f || word_path_len > total_len * 2.15f + 2.0f) {
        continue;
      }

      for (size_t u = 1; u + 1 < ulen; ++u) {
        int c = uniq_letters[u];
        float best_d2 = 1e9f;
        size_t best_p = cursor;
        for (size_t p = cursor; p < npts; ++p) {
          float d2 = keyDistSq(c, px[p], py[p]);
          if (d2 < best_d2) {
            best_d2 = d2;
            best_p = p;
          }
        }
        if (best_d2 > mid_tol_sq) {
          failed = true;
          break;
        }
        err_sum += std::sqrt(best_d2);
        cursor = best_p;
      }
      if (failed) continue;

      // Corner coverage penalty: each salient turning point should lie near at least one word letter
      float corner_pen = 0.0f;
      for (size_t ci = 0; ci < corner_count; ++ci) {
        float cx = px[corner_idx[ci]];
        float cy = py[corner_idx[ci]];
        float min_cd2 = 1e9f;
        for (size_t u = 0; u < ulen; ++u) {
          float d2 = keyDistSq(uniq_letters[u], cx, cy);
          if (d2 < min_cd2) min_cd2 = d2;
        }
        if (min_cd2 > 1.35f * 1.35f) {
          corner_pen += std::sqrt(min_cd2) * 0.85f;
        }
      }

      float avg_err = err_sum / static_cast<float>(ulen);
      float len_ratio_pen = std::fabs(word_path_len - total_len) / std::max(total_len, 1.0f);
      float freq_bonus = static_cast<float>(we.log_freq_x100) / 1400.0f;
      float score = freq_bonus - avg_err * 1.85f - len_ratio_pen * 1.35f - corner_pen * 0.65f;

      Suggestion sug{std::string_view(s, we.str_len), 0, we.log_freq_x100, wid};
      if (top_count < kTopCap) {
        top[top_count++] = ScoredCand{sug, score};
      } else {
        size_t worst = 0;
        for (size_t j = 1; j < kTopCap; ++j) {
          if (top[j].score < top[worst].score) worst = j;
        }
        if (score > top[worst].score) {
          top[worst] = ScoredCand{sug, score};
        }
      }
    }

    std::sort(top, top + top_count, [](const ScoredCand& a, const ScoredCand& b) {
      return a.score > b.score;
    });
    size_t to_copy = std::min(top_count, max_out);
    for (size_t i = 0; i < to_copy; ++i) {
      out[i] = top[i].sug;
    }
    return to_copy;
  }

 private:
  static bool isWorse(const Suggestion& a, const Suggestion& b) {
    if (a.distance != b.distance) return a.distance > b.distance;
    return a.word_id > b.word_id;
  }

  static bool isOneDeletion(std::string_view longer, std::string_view shorter) {
    size_t i = 0;
    size_t j = 0;
    bool skipped = false;
    while (i < longer.size() && j < shorter.size()) {
      if (longer[i] == shorter[j]) {
        ++i;
        ++j;
      } else {
        if (skipped) return false;
        skipped = true;
        ++i;
      }
    }
    return true;
  }

  const HashEntry* findHash(uint64_t h) const {
    uint32_t lo = 0;
    uint32_t hi = hash_count_;
    while (lo < hi) {
      uint32_t mid = lo + ((hi - lo) >> 1);
      if (hashes_[mid].hash < h) {
        lo = mid + 1;
      } else {
        hi = mid;
      }
    }
    if (lo < hash_count_ && hashes_[lo].hash == h) {
      return &hashes_[lo];
    }
    return nullptr;
  }

  ReadOnlyMappedFile mapped_;
  const FkDictHeader* hdr_ = nullptr;
  const WordEntry* words_ = nullptr;
  uint32_t word_count_ = 0;
  const HashEntry* hashes_ = nullptr;
  uint32_t hash_count_ = 0;
  const uint8_t* postings_bytes_ = nullptr;
  uint32_t posting_count_ = 0;
  const char* strpool_ = nullptr;
  uint32_t strpool_size_ = 0;
};

}  // namespace keyboard_wander

#endif  // KEYBOARD_WANDER_SYMSPELL_ENGINE_HPP_
