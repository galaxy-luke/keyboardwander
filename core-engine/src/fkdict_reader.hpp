#ifndef KEYBOARD_WANDER_FKDICT_READER_HPP_
#define KEYBOARD_WANDER_FKDICT_READER_HPP_

#include <cstdint>
#include <cstring>
#include <type_traits>

#include "keyboard_wander_core.h"

namespace keyboard_wander {

template <typename T>
inline T readUnalignedPod(const uint8_t* ptr) {
  static_assert(std::is_trivially_copyable_v<T>, "readUnalignedPod requires trivially copyable T");
  T value{};
  std::memcpy(&value, ptr, sizeof(T));
  return value;
}

constexpr char kFkDictMagic[8] = {'F', 'K', 'D', 'I', 'C', 'T', '0', '1'};
constexpr uint32_t kFkDictFormatVersion = 1u;
constexpr uint32_t kFkDictKindShorthand = 1u;
constexpr uint32_t kFkDictKindSymSpellEn = 2u;
constexpr uint32_t kFkDictKindPinyin = 3u;
constexpr uint32_t kFkDictKindTopicPack = 4u;
constexpr uint32_t kFkDictKindDictPatch = 5u;
constexpr uint32_t kFkDictKindNgram = 6u;

#pragma pack(push, 1)
struct FkDictHeader {
  char magic[8];
  uint32_t format_version;
  uint32_t min_abi_version;
  uint32_t kind;
  uint32_t flags;
  uint32_t table0_offset;
  uint32_t table0_count;
  uint32_t table1_offset;
  uint32_t table1_count;
  uint32_t table2_offset;
  uint32_t table2_count;
  uint32_t strpool_offset;
  uint32_t strpool_size;
  uint8_t payload_sha256[8];
};
#pragma pack(pop)

static_assert(sizeof(FkDictHeader) == 64, "FkDictHeader must be exactly 64 bytes");

inline bool validateFkDictHeader(const uint8_t* data, size_t size, uint32_t expected_kind,
                                 const FkDictHeader** out_hdr) {
  if (!data || size < sizeof(FkDictHeader)) return false;
  const auto* hdr = reinterpret_cast<const FkDictHeader*>(data);
  if (std::memcmp(hdr->magic, kFkDictMagic, 8) != 0) return false;
  if (hdr->format_version != kFkDictFormatVersion) return false;
  if (hdr->min_abi_version == 0u || hdr->min_abi_version > FK_ABI_VERSION) return false;
  if (hdr->kind != expected_kind) return false;
  if (hdr->table0_count > 0 && hdr->table0_offset < sizeof(FkDictHeader)) return false;
  if (hdr->table1_count > 0 && hdr->table1_offset < sizeof(FkDictHeader)) return false;
  if (hdr->table2_count > 0 && hdr->table2_offset < sizeof(FkDictHeader)) return false;
  if (hdr->strpool_size > 0 && hdr->strpool_offset < sizeof(FkDictHeader)) return false;
  if (static_cast<uint64_t>(hdr->strpool_offset) + hdr->strpool_size > size) return false;
  *out_hdr = hdr;
  return true;
}

inline uint64_t fnv1a64(const char* data, size_t len) {
  uint64_t h = 0xCBF29CE484222325ull;
  for (size_t i = 0; i < len; ++i) {
    h ^= static_cast<uint8_t>(data[i]);
    h *= 0x100000001B3ull;
  }
  return h;
}

}  // namespace keyboard_wander

#endif  // KEYBOARD_WANDER_FKDICT_READER_HPP_
