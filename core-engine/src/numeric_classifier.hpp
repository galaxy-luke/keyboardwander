#ifndef KEYBOARD_WANDER_NUMERIC_CLASSIFIER_HPP_
#define KEYBOARD_WANDER_NUMERIC_CLASSIFIER_HPP_

#include <algorithm>
#include <cstddef>
#include <cstdint>
#include <string>
#include <string_view>

namespace keyboard_wander {

// Clean-room, zero-allocation context-aware numeric + classifier scorer.
// Reads ONLY a small bounded tail captured before the active composing key when !armor_mode_.
// Strictly never reads or stores context in password, OTP, or Offline Armor fields.
enum class NumericContextKind : uint8_t {
  kNone = 0,
  kOrdinal = 1,      // e.g. "第2" + ㄅㄢˇ -> 版, "第3" + ㄘˋ -> 次
  kCount = 2,        // e.g. "共3" + ㄒㄧㄤˋ -> 項, "共5" + ㄅㄧˇ -> 筆
  kMultiDigit = 3,   // e.g. "216" + ㄒㄧㄤˋ -> 巷, "100" + ㄩㄢˊ -> 元
  kSingleDigit = 4,  // e.g. "3" + ㄅㄧˇ -> 比 (sports score vs 共5筆)
};

namespace numeric_detail {

inline bool isAsciiDigit(unsigned char c) { return c >= '0' && c <= '9'; }

inline bool isFullwidthDigit(const char* s, size_t pos, size_t len) {
  // UTF-8 for U+FF10 ('０') .. U+FF19 ('９'): EF BC 90 .. EF BC 99
  if (pos + 3 > len) return false;
  const auto* p = reinterpret_cast<const uint8_t*>(s + pos);
  return p[0] == 0xEFu && p[1] == 0xBCu && p[2] >= 0x90u && p[2] <= 0x99u;
}

inline bool endsWithUtf8(const std::string& s, size_t end, const char* suffix, size_t suf_len) {
  if (end < suf_len) return false;
  return s.compare(end - suf_len, suf_len, suffix, suf_len) == 0;
}

inline bool matchAny(const std::string& text, const char* const* list, size_t count) {
  for (size_t i = 0; i < count; ++i) {
    if (text == list[i]) return true;
  }
  return false;
}

}  // namespace numeric_detail

inline NumericContextKind classifyNumericContext(const std::string& tail) {
  if (tail.empty()) return NumericContextKind::kNone;
  size_t end = tail.size();
  while (end > 0 && (tail[end - 1] == ' ' || tail[end - 1] == '\t')) {
    --end;
  }
  if (end == 0) return NumericContextKind::kNone;

  size_t digit_count = 0;
  while (end > 0) {
    if (numeric_detail::isAsciiDigit(static_cast<unsigned char>(tail[end - 1]))) {
      --end;
      ++digit_count;
      continue;
    }
    if (end >= 3 && numeric_detail::isFullwidthDigit(tail.data(), end - 3, tail.size())) {
      end -= 3;
      ++digit_count;
      continue;
    }
    break;
  }
  if (digit_count == 0) return NumericContextKind::kNone;

  while (end > 0 && (tail[end - 1] == ' ' || tail[end - 1] == '\t')) {
    --end;
  }

  // Check ordinal marker "第"
  if (numeric_detail::endsWithUtf8(tail, end, "第", 3)) {
    return NumericContextKind::kOrdinal;
  }
  // Check explicit count / quantity cue markers
  static constexpr const char* kCountCues[] = {
      "共", "有", "約", "剩", "含", "計", "總", "近", "逾", "滿", "買", "賣", "收", "付", "需",
  };
  for (const char* cue : kCountCues) {
    if (numeric_detail::endsWithUtf8(tail, end, cue, 3)) {
      return NumericContextKind::kCount;
    }
  }
  return (digit_count >= 2) ? NumericContextKind::kMultiDigit : NumericContextKind::kSingleDigit;
}

// Returns a deterministic priority bonus (0 = no boost) for a single-syllable candidate
// immediately following a numeric expression.
inline int numericClassifierBonus(NumericContextKind ctx, const std::string& reading,
                                    const std::string& cand) {
  if (ctx == NumericContextKind::kNone || cand.empty()) return 0;

  // Ambiguous high-value homophone pairs driven directly by numeric context:
  if (reading == "ㄒㄧㄤˋ") {
    if (ctx == NumericContextKind::kCount && cand == "項") return 100;
    if (ctx == NumericContextKind::kOrdinal && cand == "項") return 100;
    if (ctx == NumericContextKind::kMultiDigit && cand == "巷") return 100;
    if (ctx == NumericContextKind::kSingleDigit && cand == "項") return 80;
    if (ctx == NumericContextKind::kSingleDigit && cand == "巷") return 70;
    return 0;
  }
  if (reading == "ㄅㄧˇ") {
    if (ctx == NumericContextKind::kCount && cand == "筆") return 100;
    if (ctx == NumericContextKind::kSingleDigit && cand == "比") return 100;
    if (ctx == NumericContextKind::kMultiDigit && cand == "筆") return 90;
    if (ctx == NumericContextKind::kMultiDigit && cand == "比") return 70;
    return 0;
  }
  if (reading == "ㄅㄢˇ") {
    if ((ctx == NumericContextKind::kOrdinal || ctx == NumericContextKind::kSingleDigit ||
         ctx == NumericContextKind::kMultiDigit) &&
        cand == "版") {
      return 95;
    }
    return 0;
  }
  if (reading == "ㄐㄧㄢˋ") {
    if ((ctx == NumericContextKind::kCount || ctx == NumericContextKind::kSingleDigit ||
         ctx == NumericContextKind::kMultiDigit) &&
        cand == "件") {
      return 90;
    }
    return 0;
  }
  if (reading == "ㄏㄠˋ") {
    if (cand == "號") return 95;
    return 0;
  }
  if (reading == "ㄌㄡˊ") {
    if (cand == "樓") return 95;
    return 0;
  }
  if (reading == "ㄉㄨㄢˋ") {
    if (cand == "段") return 90;
    return 0;
  }
  if (reading == "ㄩㄢˊ") {
    if (cand == "元") return 95;
    return 0;
  }
  if (reading == "ㄘˋ") {
    if (cand == "次") return 95;
    return 0;
  }
  if (reading == "ㄓㄤ") {
    if (ctx == NumericContextKind::kOrdinal && cand == "章") return 95;
    if (ctx == NumericContextKind::kCount && cand == "張") return 95;
    if (cand == "張") return 80;
    return 0;
  }
  if (reading == "ㄐㄧㄝˊ") {
    if (ctx == NumericContextKind::kOrdinal && cand == "節") return 95;
    return 0;
  }
  if (reading == "ㄙㄨㄟˋ") {
    if (cand == "歲") return 95;
    return 0;
  }
  if (reading == "ㄖˋ") {
    if (cand == "日") return 90;
    return 0;
  }
  if (reading == "ㄩㄝˋ") {
    if (cand == "月") return 90;
    return 0;
  }
  if (reading == "ㄋㄧㄢˊ") {
    if (cand == "年") return 90;
    return 0;
  }
  if (reading == "ㄍㄜ˙") {
    if (cand == "個") return 90;
    return 0;
  }
  return 0;
}

}  // namespace keyboard_wander

#endif  // KEYBOARD_WANDER_NUMERIC_CLASSIFIER_HPP_
