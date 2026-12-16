#ifndef KEYBOARD_WANDER_SHORTHAND_ENGINE_HPP_
#define KEYBOARD_WANDER_SHORTHAND_ENGINE_HPP_

#include <algorithm>
#include <cstdint>
#include <string_view>
#include <vector>

#include "fkdict_reader.hpp"
#include "mapped_file.hpp"

namespace keyboard_wander {

// Zero-copy mmap reader for fk_shorthand.fkdict (compiled from MIT McBopomofo data.txt).
// Maps 2..8 Bopomofo initial symbol IDs (1..37, 6 bits each, covering consonants + medials + vowels)
// into pre-ranked Top-16 Taiwanese phrases with 0 heap allocations in lookup.
class ShorthandEngine {
 public:
  static constexpr size_t kMaxSyllables = 8;

  struct Hit {
    std::string_view phrase;
    float score;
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
    if (!validateFkDictHeader(mapped.bytes(), mapped.length(), kFkDictKindShorthand, &hdr)) {
      return false;
    }
    uint64_t t0_end = static_cast<uint64_t>(hdr->table0_offset) +
                      static_cast<uint64_t>(hdr->table0_count) * sizeof(KeyEntry);
    uint64_t t1_end = static_cast<uint64_t>(hdr->table1_offset) +
                      static_cast<uint64_t>(hdr->table1_count) * sizeof(Posting);
    if (t0_end > mapped.length() || t1_end > mapped.length()) {
      return false;
    }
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

  static uint64_t packKey(const uint8_t* sym_ids, size_t count) {
    if (count < 1 || count > kMaxSyllables) return 0;
    uint64_t packed = static_cast<uint64_t>(count) << 60;
    for (size_t i = 0; i < count; ++i) {
      uint8_t id = sym_ids[i];
      if (id < 1 || id > 37) return 0;
      packed |= static_cast<uint64_t>(id) << (i * 6);
    }
    return packed;
  }

  // Maps Daqian 41-key ASCII key -> Bopomofo symbol ID 1..37 (0 if tone or non-initial).
  static uint8_t daqianKeyToSymbolId(char ch) {
    // Matches BPMF_SYMBOLS order in compile_fkdict.py:
    // 1..21: ㄅㄆㄇㄈㄉㄊㄋㄌㄍㄎㄏㄐㄑㄒㄓㄔㄕㄖㄗㄘㄙ
    // 22..24: ㄧㄨㄩ
    // 25..37: ㄚㄛㄜㄝㄞㄟㄠㄡㄢㄣㄤㄥㄦ
    switch (ch) {
      case '1': return 1;   // ㄅ
      case 'q': return 2;   // ㄆ
      case 'a': return 3;   // ㄇ
      case 'z': return 4;   // ㄈ
      case '2': return 5;   // ㄉ
      case 'w': return 6;   // ㄊ
      case 's': return 7;   // ㄋ
      case 'x': return 8;   // ㄌ
      case 'e': return 9;   // ㄍ
      case 'd': return 10;  // ㄎ
      case 'c': return 11;  // ㄏ
      case 'r': return 12;  // ㄐ
      case 'f': return 13;  // ㄑ
      case 'v': return 14;  // ㄒ
      case '5': return 15;  // ㄓ
      case 't': return 16;  // ㄔ
      case 'g': return 17;  // ㄕ
      case 'b': return 18;  // ㄖ
      case 'y': return 19;  // ㄗ
      case 'h': return 20;  // ㄘ
      case 'n': return 21;  // ㄙ
      case 'u': return 22;  // ㄧ
      case 'j': return 23;  // ㄨ
      case 'm': return 24;  // ㄩ
      case '8': return 25;  // ㄚ
      case 'i': return 26;  // ㄛ
      case 'k': return 27;  // ㄜ
      case ',': return 28;  // ㄝ
      case '9': return 29;  // ㄞ
      case 'o': return 30;  // ㄟ
      case 'l': return 31;  // ㄠ
      case '.': return 32;  // ㄡ
      case '0': return 33;  // ㄢ
      case 'p': return 34;  // ㄣ
      case ';': return 35;  // ㄤ
      case '/': return 36;  // ㄥ
      case '-': return 37;  // ㄦ
      default: return 0;
    }
  }

  static bool isDaqianToneKey(char ch) {
    return ch == '3' || ch == '4' || ch == '6' || ch == '7';
  }

  // Writes up to max_out hits into out_hits; returns count written. Zero heap allocations.
  size_t lookup(const uint8_t* sym_ids, size_t count, Hit* out_hits, size_t max_out) const {
    if (!hdr_ || !out_hits || max_out == 0) return 0;
    uint64_t key = packKey(sym_ids, count);
    if (key == 0) return 0;

    // Binary search sorted KeyEntry table
    uint32_t lo = 0;
    uint32_t hi = key_count_;
    while (lo < hi) {
      uint32_t mid = lo + ((hi - lo) >> 1);
      if (keys_[mid].key < key) {
        lo = mid + 1;
      } else {
        hi = mid;
      }
    }
    if (lo >= key_count_ || keys_[lo].key != key) return 0;

    const KeyEntry& entry = keys_[lo];
    size_t written = 0;
    uint64_t end64 = std::min<uint64_t>(
        static_cast<uint64_t>(entry.posting_start) + entry.posting_count, posting_count_);
    for (uint64_t i = entry.posting_start; i < end64 && written < max_out; ++i) {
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

 private:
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

#endif  // KEYBOARD_WANDER_SHORTHAND_ENGINE_HPP_
