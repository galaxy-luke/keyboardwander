#ifndef FONGKEY_SYMSPELL_ENGINE_HPP_
#define FONGKEY_SYMSPELL_ENGINE_HPP_

#include <algorithm>
#include <array>
#include <cctype>
#include <cstdint>
#include <cstring>
#include <string_view>

#include "fkdict_reader.hpp"
#include "mapped_file.hpp"

namespace fongkey {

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

}  // namespace fongkey

#endif  // FONGKEY_SYMSPELL_ENGINE_HPP_
