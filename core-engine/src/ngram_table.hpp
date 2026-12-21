#ifndef KEYBOARD_WANDER_NGRAM_TABLE_HPP_
#define KEYBOARD_WANDER_NGRAM_TABLE_HPP_

#include <cstddef>
#include <cstdint>
#include <string>
#include <string_view>

#include "fkdict_reader.hpp"
#include "keyboard_wander_core.h"
#include "mapped_file.hpp"

namespace keyboard_wander {

// Zero-copy mmap reader for compact quantized Bigram transitions (FKDICT01, kind = 6).
// Edges are sorted ascending by (prev_hash, cur_hash) using 64-bit FNV-1a over UTF-8 tokens.
// 0 KB private dirty RAM; O(log N) lookup (< 0.5 us).
#pragma pack(push, 1)
struct NgramEdge {
  uint64_t prev_hash;
  uint64_t cur_hash;
  int16_t chat_x100;    // Log-score delta * 100 for FK_STYLE_CHAT
  int16_t formal_x100;  // Log-score delta * 100 for FK_STYLE_FORMAL
  uint32_t flags;       // Reserved (must be 0)
};
#pragma pack(pop)

static_assert(sizeof(NgramEdge) == 24, "NgramEdge must be exactly 24 bytes");

class NgramTable {
 public:
  bool openFromPath(const char* path) {
    close();
    if (!mapped_.openPath(path)) return false;
    if (!bind()) {
      close();
      return false;
    }
    return true;
  }

  bool openFromFd(int fd, uint64_t offset, uint64_t length) {
    close();
    if (!mapped_.openFdSlice(fd, offset, length)) return false;
    if (!bind()) {
      close();
      return false;
    }
    return true;
  }

  void close() {
    edges_ = nullptr;
    edge_count_ = 0;
    queries_ = 0;
    hits_ = 0;
    mapped_.close();
  }

  bool isLoaded() const { return edges_ != nullptr && edge_count_ > 0; }
  size_t edgeCount() const { return edge_count_; }
  size_t mappedBytes() const { return mapped_.length(); }
  uint32_t hitRatePermille() const {
    return (queries_ > 0u) ? static_cast<uint32_t>((hits_ * 1000ull) / queries_) : 0u;
  }

  float scoreEdge(std::string_view prev, std::string_view cur, uint32_t style_profile) const {
    if (!isLoaded() || prev.empty() || cur.empty()) return 0.0f;
    ++queries_;
    const uint64_t ph = fnv1a64(prev.data(), prev.size());
    const uint64_t ch = fnv1a64(cur.data(), cur.size());
    size_t lo = 0;
    size_t hi = edge_count_;
    while (lo < hi) {
      size_t mid = lo + (hi - lo) / 2;
      const auto& e = edges_[mid];
      if (e.prev_hash < ph || (e.prev_hash == ph && e.cur_hash < ch)) {
        lo = mid + 1;
      } else {
        hi = mid;
      }
    }
    if (lo < edge_count_ && edges_[lo].prev_hash == ph && edges_[lo].cur_hash == ch) {
      ++hits_;
      const auto& e = edges_[lo];
      if (style_profile == FK_STYLE_CHAT) {
        return static_cast<float>(e.chat_x100) / 100.0f;
      }
      if (style_profile == FK_STYLE_FORMAL) {
        return static_cast<float>(e.formal_x100) / 100.0f;
      }
      return static_cast<float>(e.chat_x100 + e.formal_x100) / 200.0f;
    }
    return 0.0f;
  }

 private:
  bool bind() {
    const uint8_t* data = mapped_.bytes();
    const size_t size = mapped_.length();
    const FkDictHeader* hdr = nullptr;
    if (!validateFkDictHeader(data, size, kFkDictKindNgram, &hdr)) return false;
    if (hdr->table0_count == 0) return false;
    const uint64_t table_bytes = static_cast<uint64_t>(hdr->table0_count) * sizeof(NgramEdge);
    if (static_cast<uint64_t>(hdr->table0_offset) + table_bytes > size) return false;

    const auto* edges = reinterpret_cast<const NgramEdge*>(data + hdr->table0_offset);
    for (uint32_t i = 1; i < hdr->table0_count; ++i) {
      const auto& a = edges[i - 1];
      const auto& b = edges[i];
      if (b.prev_hash < a.prev_hash || (b.prev_hash == a.prev_hash && b.cur_hash <= a.cur_hash)) {
        return false;  // Must be strictly sorted ascending and deduplicated
      }
    }

    edges_ = edges;
    edge_count_ = hdr->table0_count;
    return true;
  }

  ReadOnlyMappedFile mapped_;
  const NgramEdge* edges_ = nullptr;
  size_t edge_count_ = 0;
  mutable uint64_t queries_ = 0;
  mutable uint64_t hits_ = 0;
};

}  // namespace keyboard_wander

#endif  // KEYBOARD_WANDER_NGRAM_TABLE_HPP_
