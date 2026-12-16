#ifndef KEYBOARD_WANDER_SCRATCH_ARENA_HPP_
#define KEYBOARD_WANDER_SCRATCH_ARENA_HPP_

#include <cstddef>
#include <cstdint>
#include <cstring>
#include <string_view>

namespace keyboard_wander {

// Fixed-capacity per-keystroke bump arena (default 256 KB).
// Eliminates per-keystroke malloc/free fragmentation and guarantees bounded response string lifetime.
class ScratchArena {
 public:
  static constexpr size_t kDefaultCapacity = 256u * 1024u;

  explicit ScratchArena(size_t capacity = kDefaultCapacity)
      : buf_(new uint8_t[capacity]), capacity_(capacity), offset_(0), peak_(0) {}

  ~ScratchArena() { delete[] buf_; }

  ScratchArena(const ScratchArena&) = delete;
  ScratchArena& operator=(const ScratchArena&) = delete;

  void reset() { offset_ = 0; }

  const char* copyString(std::string_view sv, uint32_t* out_len = nullptr) {
    size_t need = sv.size() + 1u;
    if (offset_ + need > capacity_) {
      if (out_len) *out_len = 0;
      return "";
    }
    char* dst = reinterpret_cast<char*>(buf_ + offset_);
    if (!sv.empty()) {
      std::memcpy(dst, sv.data(), sv.size());
    }
    dst[sv.size()] = '\0';
    offset_ += need;
    if (offset_ > peak_) peak_ = offset_;
    if (out_len) *out_len = static_cast<uint32_t>(sv.size());
    return dst;
  }

  size_t capacity() const { return capacity_; }
  size_t peak() const { return peak_; }

 private:
  uint8_t* buf_;
  size_t capacity_;
  size_t offset_;
  size_t peak_;
};

}  // namespace keyboard_wander

#endif  // KEYBOARD_WANDER_SCRATCH_ARENA_HPP_
