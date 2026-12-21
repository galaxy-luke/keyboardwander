#ifndef KEYBOARD_WANDER_OVERLAY_DICT_HPP_
#define KEYBOARD_WANDER_OVERLAY_DICT_HPP_

#include <algorithm>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <string>
#include <string_view>
#include <vector>

#include "fkdict_reader.hpp"
#include "keyboard_wander_core.h"
#include "mapped_file.hpp"

namespace keyboard_wander {

// Zero-copy mmap reader for declarative TopicPack (kind = 4) and DictPatch (kind = 5).
// Format uses the standard 64-byte FkDictHeader (magic="FKDICT01", format_version=1).
// table0 stores OverlayEntry records sorted ascending by key_hash (fnv1a64 of reading key).
// 0 KB private dirty RAM; O(log N) binary lookup (< 1 us).
#pragma pack(push, 1)
struct OverlayEntry {
  uint64_t key_hash;
  uint32_t text_off;
  uint16_t text_len;
  int16_t score_delta_x100;  // Positive boosts, negative demotes (fixed-point * 100)
  uint8_t action;            // 0 = boost/add, 1 = block/suppress, 2 = protect_top1
  uint8_t style_mask;        // 0 = all styles, bit 0 (1) = chat, bit 1 (2) = formal
  uint16_t flags;            // Reserved (must be 0)
};
#pragma pack(pop)

static_assert(sizeof(OverlayEntry) == 20, "OverlayEntry must be exactly 20 bytes");

constexpr uint8_t kOverlayActionBoostOrAdd = 0u;
constexpr uint8_t kOverlayActionBlock = 1u;
constexpr uint8_t kOverlayActionProtectTop1 = 2u;

struct OverlayHit {
  std::string_view text;
  float score_delta;
  uint8_t action;
  uint8_t style_mask;
};

class OverlayDict {
 public:
  bool openFromPath(const char* path, uint32_t expected_kind) {
    close();
    if (!mapped_.openPath(path)) return false;
    if (!bind(expected_kind)) {
      close();
      return false;
    }
    return true;
  }

  bool openFromFd(int fd, uint64_t offset, uint64_t length, uint32_t expected_kind) {
    close();
    if (!mapped_.openFdSlice(fd, offset, length)) return false;
    if (!bind(expected_kind)) {
      close();
      return false;
    }
    return true;
  }

  void close() {
    entries_bytes_ = nullptr;
    entry_count_ = 0;
    strpool_ = nullptr;
    strpool_size_ = 0;
    kind_ = 0;
    mapped_.close();
  }

  bool isLoaded() const { return entries_bytes_ != nullptr && entry_count_ > 0; }
  uint32_t kind() const { return kind_; }
  size_t mappedBytes() const { return mapped_.length(); }

  void lookup(const std::string& reading_key, uint32_t style_profile,
              std::vector<OverlayHit>* out) const {
    if (!isLoaded() || reading_key.empty() || !out) return;
    uint64_t h = fnv1a64(reading_key.data(), reading_key.size());
    size_t lo = 0;
    size_t hi = entry_count_;
    while (lo < hi) {
      size_t mid = lo + (hi - lo) / 2;
      if (readEntry(mid).key_hash < h) {
        lo = mid + 1;
      } else {
        hi = mid;
      }
    }
    for (size_t i = lo; i < entry_count_; ++i) {
      const OverlayEntry e = readEntry(i);
      if (e.key_hash != h) break;
      if (!matchesStyle(e.style_mask, style_profile)) continue;
      if (e.text_len == 0 || static_cast<uint64_t>(e.text_off) + e.text_len > strpool_size_) {
        continue;
      }
      out->push_back(OverlayHit{
          std::string_view(strpool_ + e.text_off, e.text_len),
          static_cast<float>(e.score_delta_x100) / 100.0f,
          e.action,
          e.style_mask,
      });
    }
  }

 private:
  OverlayEntry readEntry(size_t index) const {
    return readUnalignedPod<OverlayEntry>(entries_bytes_ + index * sizeof(OverlayEntry));
  }

  static bool matchesStyle(uint8_t style_mask, uint32_t style_profile) {
    if (style_mask == 0u || style_profile == FK_STYLE_BALANCED) return true;
    if (style_profile == FK_STYLE_CHAT) return (style_mask & 0x01u) != 0u;
    if (style_profile == FK_STYLE_FORMAL) return (style_mask & 0x02u) != 0u;
    return true;
  }

  bool bind(uint32_t expected_kind) {
    const uint8_t* data = mapped_.bytes();
    const size_t size = mapped_.length();
    const FkDictHeader* hdr = nullptr;
    if (!validateFkDictHeader(data, size, expected_kind, &hdr)) return false;
    if (hdr->table1_count != 0u || hdr->table2_count != 0u) return false;

    const uint64_t table_bytes = static_cast<uint64_t>(hdr->table0_count) * sizeof(OverlayEntry);
    if (hdr->table0_count == 0) return false;
    if (static_cast<uint64_t>(hdr->table0_offset) + table_bytes > size) return false;

    const uint8_t* entries_bytes = data + hdr->table0_offset;
    const char* pool = reinterpret_cast<const char*>(data + hdr->strpool_offset);
    // Validate sort order & string bounds upfront using unaligned-safe memcpy reads
    uint64_t prev_hash = 0;
    for (uint32_t i = 0; i < hdr->table0_count; ++i) {
      const OverlayEntry e = readUnalignedPod<OverlayEntry>(entries_bytes + i * sizeof(OverlayEntry));
      if (i > 0 && e.key_hash < prev_hash) return false;
      if (static_cast<uint64_t>(e.text_off) + e.text_len > hdr->strpool_size) {
        return false;
      }
      if (e.action > kOverlayActionProtectTop1) return false;
      prev_hash = e.key_hash;
    }

    entries_bytes_ = entries_bytes;
    entry_count_ = hdr->table0_count;
    strpool_ = pool;
    strpool_size_ = hdr->strpool_size;
    kind_ = expected_kind;
    return true;
  }

  ReadOnlyMappedFile mapped_;
  const uint8_t* entries_bytes_ = nullptr;
  size_t entry_count_ = 0;
  const char* strpool_ = nullptr;
  size_t strpool_size_ = 0;
  uint32_t kind_ = 0;
};

}  // namespace keyboard_wander

#endif  // KEYBOARD_WANDER_OVERLAY_DICT_HPP_
