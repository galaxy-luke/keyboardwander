#ifndef KEYBOARD_WANDER_MAPPED_FILE_HPP_
#define KEYBOARD_WANDER_MAPPED_FILE_HPP_

#include <cstddef>
#include <cstdint>
#include <fcntl.h>
#include <limits>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>
#include <utility>

namespace keyboard_wander {

// Cross-platform POSIX read-only mmap wrapper (Linux/WSL2, Android, iOS).
// Supports both file path AND pre-opened (fd, offset, length) slices (e.g. Android AssetManager.openFd).
// Handles arbitrary offsets transparently by aligning the mmap window down to sysconf(_SC_PAGESIZE).
class ReadOnlyMappedFile {
 public:
  ReadOnlyMappedFile() = default;
  ~ReadOnlyMappedFile() { close(); }

  ReadOnlyMappedFile(const ReadOnlyMappedFile&) = delete;
  ReadOnlyMappedFile& operator=(const ReadOnlyMappedFile&) = delete;

  ReadOnlyMappedFile(ReadOnlyMappedFile&& other) noexcept
      : owned_fd_(std::exchange(other.owned_fd_, -1)),
        map_base_(std::exchange(other.map_base_, nullptr)),
        map_len_(std::exchange(other.map_len_, 0)),
        data_(std::exchange(other.data_, nullptr)),
        length_(std::exchange(other.length_, 0)) {}

  ReadOnlyMappedFile& operator=(ReadOnlyMappedFile&& other) noexcept {
    if (this != &other) {
      close();
      owned_fd_ = std::exchange(other.owned_fd_, -1);
      map_base_ = std::exchange(other.map_base_, nullptr);
      map_len_ = std::exchange(other.map_len_, 0);
      data_ = std::exchange(other.data_, nullptr);
      length_ = std::exchange(other.length_, 0);
    }
    return *this;
  }

  bool openPath(const char* path) {
    close();
    if (!path || !*path) return false;
    int fd = ::open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return false;
    struct stat sb {};
    if (::fstat(fd, &sb) != 0 || sb.st_size <= 0) {
      ::close(fd);
      return false;
    }
    owned_fd_ = fd;
    if (!mapSlice(fd, 0, static_cast<uint64_t>(sb.st_size))) {
      close();
      return false;
    }
    return true;
  }

  bool openFdSlice(int fd, uint64_t offset, uint64_t length) {
    close();
    if (fd < 0 || length == 0) return false;
    return mapSlice(fd, offset, length);
  }

  void close() {
    if (map_base_ != nullptr && map_len_ > 0) {
      ::munmap(map_base_, map_len_);
    }
    if (owned_fd_ >= 0) {
      ::close(owned_fd_);
    }
    owned_fd_ = -1;
    map_base_ = nullptr;
    map_len_ = 0;
    data_ = nullptr;
    length_ = 0;
  }

  bool isOpen() const { return data_ != nullptr && length_ > 0; }
  const uint8_t* bytes() const { return data_; }
  const char* chars() const { return reinterpret_cast<const char*>(data_); }
  size_t length() const { return length_; }

 private:
  bool mapSlice(int fd, uint64_t offset, uint64_t length) {
    if (fd < 0 || length == 0) return false;
    struct stat sb {};
    if (::fstat(fd, &sb) != 0 || sb.st_size <= 0) {
      return false;
    }
    const uint64_t file_size = static_cast<uint64_t>(sb.st_size);
    if (offset > file_size || length > file_size - offset) {
      return false;
    }

    long page_size_l = ::sysconf(_SC_PAGESIZE);
    uint64_t page_size = (page_size_l > 0) ? static_cast<uint64_t>(page_size_l) : 4096u;
    uint64_t aligned_offset = offset & ~(page_size - 1u);
    uint64_t delta = offset - aligned_offset;
    if (aligned_offset > static_cast<uint64_t>(std::numeric_limits<off_t>::max())) {
      return false;
    }
    const uint64_t max_size_t = static_cast<uint64_t>(std::numeric_limits<size_t>::max());
    if (length > max_size_t - delta) {
      return false;
    }
    uint64_t total_len = length + delta;

    void* ptr = ::mmap(nullptr, static_cast<size_t>(total_len), PROT_READ, MAP_SHARED, fd,
                       static_cast<off_t>(aligned_offset));
    if (ptr == MAP_FAILED) {
      return false;
    }
    map_base_ = ptr;
    map_len_ = static_cast<size_t>(total_len);
    data_ = static_cast<const uint8_t*>(ptr) + delta;
    length_ = static_cast<size_t>(length);
    return true;
  }

  int owned_fd_ = -1;
  void* map_base_ = nullptr;
  size_t map_len_ = 0;
  const uint8_t* data_ = nullptr;
  size_t length_ = 0;
};

}  // namespace keyboard_wander

#endif  // KEYBOARD_WANDER_MAPPED_FILE_HPP_
