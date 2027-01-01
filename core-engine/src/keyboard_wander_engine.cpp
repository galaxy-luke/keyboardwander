#include "keyboard_wander_engine.hpp"

#include <algorithm>
#include <cctype>
#include <chrono>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <unordered_map>
#include <unordered_set>

#include "ParselessPhraseDB.h"

namespace keyboard_wander {

namespace {

using SteadyClock = std::chrono::steady_clock;

bool isAsciiAlphaString(const std::string& s) {
  if (s.empty()) return false;
  for (unsigned char c : s) {
    if (!std::isalpha(c)) return false;
  }
  return true;
}

std::string applyShiftCase(const std::string& word, const std::string& raw) {
  if (word.empty() || raw.empty()) return word;
  bool all_upper = true;
  for (unsigned char c : raw) {
    if (std::isalpha(c) && !std::isupper(c)) {
      all_upper = false;
      break;
    }
  }
  if (all_upper && raw.size() >= 2) {
    std::string out = word;
    for (char& c : out) c = static_cast<char>(std::toupper(static_cast<unsigned char>(c)));
    return out;
  }
  if (std::isupper(static_cast<unsigned char>(raw[0]))) {
    std::string out = word;
    out[0] = static_cast<char>(std::toupper(static_cast<unsigned char>(out[0])));
    return out;
  }
  // Preserve explicit CamelCase (e.g. "iPhone", "eBay", "macOS") on exact case-insensitive match
  if (word.size() == raw.size()) {
    bool has_internal_upper = false;
    bool eq_ci = true;
    for (size_t i = 0; i < raw.size(); ++i) {
      if (i > 0 && std::isupper(static_cast<unsigned char>(raw[i]))) has_internal_upper = true;
      if (std::tolower(static_cast<unsigned char>(raw[i])) !=
          std::tolower(static_cast<unsigned char>(word[i]))) {
        eq_ci = false;
        break;
      }
    }
    if (eq_ci && has_internal_upper) return raw;
  }
  return word;
}

bool isStandaloneValidBopomofo(const Formosa::Mandarin::BPMF& syl) {
  if (syl.isEmpty()) return false;
  // In Mandarin phonology, bare consonants outside ㄓㄔㄕㄖㄗㄘㄙ cannot stand alone without a medial/vowel.
  if (syl.hasMiddleVowel() || syl.hasVowel()) return true;
  return syl.belongsToZCSRClass();
}

bool isRawBopomofoGlyph(const std::string& utf8) {
  // UTF-8 range for U+3105 (E3 84 85) .. U+312F (E3 84 AF)
  return utf8.size() == 3 &&
         static_cast<unsigned char>(utf8[0]) == 0xE3 &&
         static_cast<unsigned char>(utf8[1]) == 0x84 &&
         static_cast<unsigned char>(utf8[2]) >= 0x85 &&
         static_cast<unsigned char>(utf8[2]) <= 0xAF;
}

bool decodeSingleUtf8Codepoint(const char* s, size_t len, uint32_t* out_cp) {
  if (!s || len == 0 || !out_cp) return false;
  const auto* p = reinterpret_cast<const uint8_t*>(s);
  if (len == 3 && (p[0] & 0xF0u) == 0xE0u && (p[1] & 0xC0u) == 0x80u && (p[2] & 0xC0u) == 0x80u) {
    uint32_t cp = ((p[0] & 0x0Fu) << 12) | ((p[1] & 0x3Fu) << 6) | (p[2] & 0x3Fu);
    if (cp >= 0x800u && !(cp >= 0xD800u && cp <= 0xDFFFu)) {
      *out_cp = cp;
      return true;
    }
  } else if (len == 4 && (p[0] & 0xF8u) == 0xF0u && (p[1] & 0xC0u) == 0x80u &&
             (p[2] & 0xC0u) == 0x80u && (p[3] & 0xC0u) == 0x80u) {
    uint32_t cp =
        ((p[0] & 0x07u) << 18) | ((p[1] & 0x3Fu) << 12) | ((p[2] & 0x3Fu) << 6) | (p[3] & 0x3Fu);
    if (cp >= 0x10000u && cp <= 0x10FFFFu) {
      *out_cp = cp;
      return true;
    }
  }
  return false;
}

bool isCjkHanziCodepoint(uint32_t cp) {
  return (cp >= 0x4E00u && cp <= 0x9FFFu) ||
         (cp >= 0x3400u && cp <= 0x4DBFu) ||
         (cp >= 0xF900u && cp <= 0xFAFFu) ||
         (cp >= 0x20000u && cp <= 0x2EBEFu);
}

void extractLastTwoNonSpaceUtf8Chars(const char* utf8, size_t len,
                                     std::string* out_prev1, std::string* out_prev2) {
  out_prev1->clear();
  out_prev2->clear();
  if (!utf8 || len == 0) return;

  size_t end = len;
  while (end > 0 && (utf8[end - 1] == ' ' || utf8[end - 1] == '\n' ||
                     utf8[end - 1] == '\r' || utf8[end - 1] == '\t')) {
    --end;
  }
  if (end == 0) return;

  std::vector<std::pair<size_t, size_t>> cps;
  for (size_t i = 0; i < end;) {
    unsigned char b0 = static_cast<unsigned char>(utf8[i]);
    size_t clen = (b0 < 0x80u) ? 1u : ((b0 & 0xE0u) == 0xC0u) ? 2u : ((b0 & 0xF0u) == 0xE0u) ? 3u : 4u;
    if (i + clen > end) clen = end - i;
    cps.emplace_back(i, clen);
    i += clen;
  }
  if (cps.empty()) return;

  const auto& last = cps.back();
  uint32_t cp1 = 0;
  if (!decodeSingleUtf8Codepoint(utf8 + last.first, last.second, &cp1) || !isCjkHanziCodepoint(cp1)) {
    return;
  }
  out_prev1->assign(utf8 + last.first, last.second);

  if (cps.size() >= 2) {
    const auto& prev = cps[cps.size() - 2];
    uint32_t cp2 = 0;
    if (decodeSingleUtf8Codepoint(utf8 + prev.first, prev.second, &cp2) && isCjkHanziCodepoint(cp2)) {
      out_prev2->assign(utf8 + prev.first, prev.second + last.second);
    }
  }
}

bool isComponentReverse(const Formosa::Mandarin::BPMF& cur, const Formosa::Mandarin::BPMF& incoming) {
  return (incoming.hasConsonant() && (cur.hasMiddleVowel() || cur.hasVowel())) ||
         (incoming.hasMiddleVowel() && cur.hasVowel());
}

std::string daqianAsciiToBopomofo(const std::string& raw) {
  std::string out;
  out.reserve(raw.size() * 3);
  for (char ch : raw) {
    char c = static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));
    switch (c) {
      case '1': out += "ㄅ"; break;
      case 'q': out += "ㄆ"; break;
      case 'a': out += "ㄇ"; break;
      case 'z': out += "ㄈ"; break;
      case '2': out += "ㄉ"; break;
      case 'w': out += "ㄊ"; break;
      case 's': out += "ㄋ"; break;
      case 'x': out += "ㄌ"; break;
      case 'e': out += "ㄍ"; break;
      case 'd': out += "ㄎ"; break;
      case 'c': out += "ㄏ"; break;
      case 'r': out += "ㄐ"; break;
      case 'f': out += "ㄑ"; break;
      case 'v': out += "ㄒ"; break;
      case '5': out += "ㄓ"; break;
      case 't': out += "ㄔ"; break;
      case 'g': out += "ㄕ"; break;
      case 'b': out += "ㄖ"; break;
      case 'y': out += "ㄗ"; break;
      case 'h': out += "ㄘ"; break;
      case 'n': out += "ㄙ"; break;
      case 'u': out += "ㄧ"; break;
      case 'j': out += "ㄨ"; break;
      case 'm': out += "ㄩ"; break;
      case '8': out += "ㄚ"; break;
      case 'i': out += "ㄛ"; break;
      case 'k': out += "ㄜ"; break;
      case ',': out += "ㄝ"; break;
      case '9': out += "ㄞ"; break;
      case 'o': out += "ㄟ"; break;
      case 'l': out += "ㄠ"; break;
      case '.': out += "ㄡ"; break;
      case '0': out += "ㄢ"; break;
      case 'p': out += "ㄣ"; break;
      case ';': out += "ㄤ"; break;
      case '/': out += "ㄥ"; break;
      case '-': out += "ㄦ"; break;
      case '3': out += "ˇ"; break;
      case '4': out += "ˋ"; break;
      case '6': out += "ˊ"; break;
      case '7': out += "˙"; break;
      default: out.push_back(ch); break;
    }
  }
  return out;
}

bool hasRealMandarinUnigram(const std::shared_ptr<Formosa::Gramambular2::LanguageModel>& lm,
                            const Formosa::Mandarin::BPMF& syl,
                            const std::string& reading) {
  if (!lm || !isStandaloneValidBopomofo(syl)) return false;
  auto unigrams = lm->getUnigrams(reading);
  for (const auto& u : unigrams) {
    if (!isRawBopomofoGlyph(u.value())) return true;
  }
  return false;
}

bool hasAnyTonedMandarinUnigram(const std::shared_ptr<Formosa::Gramambular2::LanguageModel>& lm,
                                 const Formosa::Mandarin::BPMF& syl) {
  if (!lm || !isStandaloneValidBopomofo(syl)) return false;
  static const char* kTones[5] = {"", "ˊ", "ˇ", "ˋ", "˙"};
  std::string base = syl.composedString();
  for (int t = 0; t < 5; ++t) {
    auto unigrams = lm->getUnigrams(base + kTones[t]);
    for (const auto& u : unigrams) {
      if (!isRawBopomofoGlyph(u.value())) return true;
    }
  }
  return false;
}

struct DaqianKeyPos {
  char key;
  float col;
  float row;
};

constexpr DaqianKeyPos kDaqianGrid[41] = {
    // Row 0
    {'1', 0.0f, 0.0f}, {'2', 1.0f, 0.0f}, {'3', 2.0f, 0.0f}, {'4', 3.0f, 0.0f}, {'5', 4.0f, 0.0f},
    {'6', 5.0f, 0.0f}, {'7', 6.0f, 0.0f}, {'8', 7.0f, 0.0f}, {'9', 8.0f, 0.0f}, {'0', 9.0f, 0.0f},
    // Row 1
    {'q', 0.0f, 1.0f}, {'w', 1.0f, 1.0f}, {'e', 2.0f, 1.0f}, {'r', 3.0f, 1.0f}, {'t', 4.0f, 1.0f},
    {'y', 5.0f, 1.0f}, {'u', 6.0f, 1.0f}, {'i', 7.0f, 1.0f}, {'o', 8.0f, 1.0f}, {'p', 9.0f, 1.0f},
    // Row 2
    {'a', 0.0f, 2.0f}, {'s', 1.0f, 2.0f}, {'d', 2.0f, 2.0f}, {'f', 3.0f, 2.0f}, {'g', 4.0f, 2.0f},
    {'h', 5.0f, 2.0f}, {'j', 6.0f, 2.0f}, {'k', 7.0f, 2.0f}, {'l', 8.0f, 2.0f}, {';', 9.0f, 2.0f},
    // Row 3
    {'z', 0.0f, 3.0f}, {'x', 1.0f, 3.0f}, {'c', 2.0f, 3.0f}, {'v', 3.0f, 3.0f}, {'b', 4.0f, 3.0f},
    {'n', 5.0f, 3.0f}, {'m', 6.0f, 3.0f}, {',', 7.0f, 3.0f}, {'.', 8.0f, 3.0f}, {'/', 9.0f, 3.0f},
    // Row 4 (bottom ㄦ)
    {'-', 6.5f, 4.0f},
};

bool findDaqianGridPos(char ch, float* out_col, float* out_row) {
  char lc = static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));
  for (const auto& k : kDaqianGrid) {
    if (k.key == lc) {
      *out_col = k.col;
      *out_row = k.row;
      return true;
    }
  }
  return false;
}

float bestRealUnigramScore(const std::shared_ptr<Formosa::Gramambular2::LanguageModel>& lm,
                           const Formosa::Mandarin::BPMF& syl,
                           const std::string& reading,
                           bool* out_found) {
  *out_found = false;
  if (!lm || !isStandaloneValidBopomofo(syl)) return -1e9f;
  auto unigrams = lm->getUnigrams(reading);
  float best = -1e9f;
  for (const auto& u : unigrams) {
    if (isRawBopomofoGlyph(u.value())) continue;
    float sc = static_cast<float>(u.score());
    if (!(*out_found) || sc > best) {
      best = sc;
      *out_found = true;
    }
  }
  return best;
}

float bestAnyTonedUnigramScore(const std::shared_ptr<Formosa::Gramambular2::LanguageModel>& lm,
                               const Formosa::Mandarin::BPMF& syl,
                               bool* out_found) {
  *out_found = false;
  if (!isStandaloneValidBopomofo(syl)) return -1e9f;
  static const char* kTones[5] = {"", "ˊ", "ˇ", "ˋ", "˙"};
  std::string base = syl.composedString();
  float best = -1e9f;
  for (int t = 0; t < 5; ++t) {
    bool found_t = false;
    float sc = bestRealUnigramScore(lm, syl, base + kTones[t], &found_t);
    if (found_t) {
      // Slightly prefer syllables that also have a valid Tone-1 reading when rescuing non-tone keys
      float adj = (t == 0) ? sc : (sc - 0.8f);
      if (!(*out_found) || adj > best) {
        best = adj;
        *out_found = true;
      }
    }
  }
  return best;
}

}  // namespace

KeyboardWanderEngine::KeyboardWanderEngine()
    : reading_buf_(Formosa::Mandarin::BopomofoKeyboardLayout::StandardLayout()),
      toneless_buf_(Formosa::Mandarin::BopomofoKeyboardLayout::StandardLayout()),
      user_db_(std::make_unique<InMemoryUserDb>()) {}

KeyboardWanderEngine::~KeyboardWanderEngine() {
  // Never call refreshComposingIfActive() during destruction (noexcept destructor safety).
  if (composite_lm_) {
    composite_lm_->clearUserPhrases();
  }
}

bool KeyboardWanderEngine::openAsset(const fk_asset_ref_t& ref, ReadOnlyMappedFile* out) {
  if (ref.fd >= 0 && ref.length > 0) {
    return out->openFdSlice(ref.fd, ref.offset, ref.length);
  }
  if (ref.path && ref.path[0] != '\0') {
    return out->openPath(ref.path);
  }
  return false;
}

fk_status_t KeyboardWanderEngine::init(const fk_config_t& config) {
  auto t0 = SteadyClock::now();

  if (config.struct_size != sizeof(fk_config_t) || config.abi_version != FK_ABI_VERSION) {
    ++error_count_;
    return FK_ERR_ABI_MISMATCH;
  }

  // 1. Load McBopomofo data.txt via zero-copy mmap
  if (!openAsset(config.mcb_data, &mcb_mapped_)) {
    ++error_count_;
    return FK_ERR_LOAD_FAILED;
  }
  auto db = McBopomofo::ParselessPhraseDB::CreateValidatedDB(mcb_mapped_.chars(),
                                                             mcb_mapped_.length());
  if (!db) {
    ++error_count_;
    return FK_ERR_LOAD_FAILED;
  }
  base_lm_ = std::make_shared<McBopomofo::McBopomofoLM>();
  base_lm_->loadLanguageModel(std::move(db));
  composite_lm_ = std::make_shared<CompositeLanguageModel>(
      base_lm_, &mounted_packs_, &dictpatch_, &style_profile_);
  lm_ = composite_lm_;
  grid_ = std::make_unique<Formosa::Gramambular2::ReadingGrid>(lm_);
  grid_->setReadingSeparator("-");

  // 2. Load pre-compiled shorthand .fkdict (optional but expected)
  {
    ReadOnlyMappedFile sh_map;
    if (openAsset(config.shorthand_dict, &sh_map)) {
      if (!shorthand_.load(std::move(sh_map))) {
        ++error_count_;
      }
    }
  }

  // 3. Load pre-compiled SymSpell English .fkdict (optional but expected)
  {
    ReadOnlyMappedFile en_map;
    if (openAsset(config.symspell_en_dict, &en_map)) {
      if (!symspell_.load(std::move(en_map))) {
        ++error_count_;
      }
    }
  }

  // 3b. Load optional associated-phrases-v2.txt via zero-copy mmap for next-word prediction
  if (openAsset(config.assoc_phrases, &assoc_mapped_)) {
    auto assoc_db = McBopomofo::ParselessPhraseDB::CreateValidatedDB(assoc_mapped_.chars(),
                                                                     assoc_mapped_.length());
    if (assoc_db) {
      base_lm_->loadAssociatedPhrasesV2(std::move(assoc_db));
    }
  }

  // 4. Configure OpenCC data directory (lazy-loaded only when mode != OFF)
  if (config.opencc_data_dir && config.opencc_data_dir[0] != '\0') {
    opencc_.setDataDir(config.opencc_data_dir);
  }

  // 5. Initial armor state (tracked separately from db_read_only_ so attachUserDb never clobbers Armor Mode!)
  armor_mode_ = (config.armor_mode_init != 0);
  db_read_only_ = false;
  if (composite_lm_) composite_lm_->setUserPhrasesEnabled(!armor_mode_);
  user_db_->setLearningFrozen(armor_mode_ || db_read_only_);

  clearComposingState();

  auto t1 = SteadyClock::now();
  cold_start_us_ = static_cast<uint64_t>(
      std::chrono::duration_cast<std::chrono::microseconds>(t1 - t0).count());
  return FK_OK;
}

void KeyboardWanderEngine::clearComposingState() {
  key_history_.clear();
  raw_ascii_.clear();
  shorthand_syms_.clear();
  toneless_initials_.clear();
  toneless_syllables_.clear();
  reading_buf_.clear();
  toneless_buf_.clear();
  if (grid_) grid_->clear();
  current_candidates_.clear();
  english_mode_active_ = false;
  pinyin_mode_active_ = false;
  pinyin_segmented_preview_.clear();
  no_mixed_english_ = false;
  no_auto_correct_ = false;
  no_toneless_shorthand_ = false;
  no_order_tolerance_ = false;
  no_segment_edit_ = false;
  no_first_symbol_assoc_ = false;
  any_tone_typed_ = false;
  shorthand_eligible_ = true;
  track_a_broken_ = false;
  toneless_broken_ = false;
  any_reverse_seen_ = false;
  segment_cursor_active_ = false;
  edit_cursor_ = 0;
  segment_overrides_.clear();
  track_r_won_top1_ = false;
  strong_toneless_suppressed_track_r_ = false;
  track_r_reading_display_.clear();
  first_bopomofo_sym_.clear();
  active_walk_sentence_.clear();
  active_reading_key_.clear();
  active_seg_utf16_start_ = 0;
  active_seg_utf16_end_ = 0;
  neighbor_repair_level_ = FK_ZHUYIN_REPAIR_OFF;
  cur_syl_key_indices_.clear();
  grid_syl_key_indices_.clear();
}

void KeyboardWanderEngine::setPrecedingContext(const char* preceding_utf8, size_t in_len) {
  if (armor_mode_ || !preceding_utf8 || in_len == 0) {
    preceding_prev1_.clear();
    preceding_prev2_.clear();
    preceding_tail_.clear();
    return;
  }
  extractLastTwoNonSpaceUtf8Chars(preceding_utf8, in_len, &preceding_prev1_, &preceding_prev2_);
  constexpr size_t kMaxPrecedingTailBytes = 24u;
  if (in_len <= kMaxPrecedingTailBytes) {
    preceding_tail_.assign(preceding_utf8, in_len);
  } else {
    size_t start = in_len - kMaxPrecedingTailBytes;
    // Align forward to a valid UTF-8 codepoint lead byte (skip continuation bytes 10xxxxxx).
    while (start < in_len && (static_cast<uint8_t>(preceding_utf8[start]) & 0xC0u) == 0x80u) {
      ++start;
    }
    preceding_tail_.assign(preceding_utf8 + start, in_len - start);
  }
}

void KeyboardWanderEngine::reset() {
  clearComposingState();
  preceding_prev1_.clear();
  preceding_prev2_.clear();
  preceding_tail_.clear();
}

void KeyboardWanderEngine::setArmorMode(bool enabled) {
  armor_mode_ = enabled;
  if (armor_mode_) {
    preceding_prev1_.clear();
    preceding_prev2_.clear();
    preceding_tail_.clear();
  }
  if (composite_lm_) {
    composite_lm_->setUserPhrasesEnabled(!armor_mode_);
  }
  if (user_db_) user_db_->setLearningFrozen(armor_mode_ || db_read_only_);
  refreshComposingIfActive();
}

fk_status_t KeyboardWanderEngine::setOpenCcMode(fk_opencc_mode_t mode) {
  return opencc_.setMode(mode) ? FK_OK : FK_ERR_LOAD_FAILED;
}

int32_t KeyboardWanderEngine::convertText(fk_opencc_mode_t mode, const char* utf8_in, size_t in_len,
                                   char* utf8_out, size_t out_capacity) {
  if (!utf8_in || !utf8_out || out_capacity == 0) return FK_ERR_INVALID_ARG;
  std::string out;
  if (!opencc_.convertWithModeChecked(mode, std::string(utf8_in, in_len), &out)) {
    ++error_count_;
    return FK_ERR_LOAD_FAILED;
  }
  if (out.size() + 1 > out_capacity) return FK_ERR_OOM;
  std::memcpy(utf8_out, out.data(), out.size());
  utf8_out[out.size()] = '\0';
  return static_cast<int32_t>(out.size());
}

fk_status_t KeyboardWanderEngine::attachUserDb(const char* /*base_path*/, const char* /*delta_path*/,
                                        bool read_only) {
  db_read_only_ = read_only;
  if (user_db_) {
    user_db_->setMode(read_only ? UserDbMode::kReadOnly : UserDbMode::kReadWriteEncrypted);
    user_db_->setLearningFrozen(armor_mode_ || db_read_only_);
  }
  return FK_OK;
}

void KeyboardWanderEngine::detachUserDb() {
  db_read_only_ = true;
  clearUserPhrases();
  if (user_db_) {
    user_db_->setMode(UserDbMode::kReadOnly);
    user_db_->setLearningFrozen(true);
  }
}

void KeyboardWanderEngine::setUserDbMode(uint32_t mode) {
  if (!user_db_) return;
  UserDbMode m = UserDbMode::kMemory;
  if (mode == 1u) m = UserDbMode::kReadOnly;
  else if (mode == 2u) m = UserDbMode::kReadWriteEncrypted;
  user_db_->setMode(m);
  db_read_only_ = (m == UserDbMode::kReadOnly);
  user_db_->setLearningFrozen(armor_mode_ || db_read_only_);
}

fk_status_t KeyboardWanderEngine::importUserBoost(const char* ns, const char* key, const char* phrase,
                                           uint32_t count) {
  if (!ns || !key || !phrase) return FK_ERR_INVALID_ARG;
  if (!user_db_) return FK_ERR_NOT_READY;
  user_db_->importSelection(ns, key, phrase, count);
  return FK_OK;
}

fk_status_t KeyboardWanderEngine::removeUserBoost(const char* ns, const char* key,
                                                  const char* phrase) {
  if (!ns || !key || !phrase || !ns[0] || !key[0] || !phrase[0]) return FK_ERR_INVALID_ARG;
  if (!user_db_) return FK_ERR_NOT_READY;
  user_db_->removeSelection(ns, key, phrase);
  return FK_OK;
}

void KeyboardWanderEngine::clearUserBoosts() {
  if (user_db_) user_db_->clearMemoryCache();
}

fk_status_t KeyboardWanderEngine::setUserPhrases(const char* utf8_lines, size_t len) {
  if (!composite_lm_) return FK_ERR_NOT_READY;
  constexpr size_t kMaxUserPhrasesBytes = 2u * 1024u * 1024u;
  if (len > kMaxUserPhrasesBytes) return FK_ERR_INVALID_ARG;
  if (len > 0u && (!utf8_lines || std::memchr(utf8_lines, '\0', len) != nullptr)) {
    return FK_ERR_INVALID_ARG;
  }

  composite_lm_->setUserPhrases(utf8_lines, len);
  composite_lm_->setUserPhrasesEnabled(!armor_mode_);
  refreshComposingIfActive();
  return FK_OK;
}

void KeyboardWanderEngine::clearUserPhrases() {
  if (composite_lm_) {
    composite_lm_->clearUserPhrases();
  }
  refreshComposingIfActive();
}

int32_t KeyboardWanderEngine::popLearnedEvent(char* utf8_out, size_t out_capacity) {
  if (!utf8_out || out_capacity == 0) return FK_ERR_INVALID_ARG;
  utf8_out[0] = '\0';
  if (!user_db_) return 0;
  const size_t next_size = user_db_->peekLastRecordedSerializedSize();
  if (next_size > 0u && next_size + 1u > out_capacity) {
    // Drop oversized event so it cannot permanently head-of-line block the queue.
    std::string ns, key, phrase;
    user_db_->popLastRecorded(&ns, &key, &phrase);
    if (!ns.empty()) fk_secure_zero(ns.data(), ns.size());
    if (!key.empty()) fk_secure_zero(key.data(), key.size());
    if (!phrase.empty()) fk_secure_zero(phrase.data(), phrase.size());
    return FK_ERR_OOM;
  }
  std::string ns, key, phrase;
  if (!user_db_->popLastRecorded(&ns, &key, &phrase)) return 0;
  size_t total = ns.size() + 1u + key.size() + 1u + phrase.size();
  if (total + 1u > out_capacity) return FK_ERR_OOM;
  char* p = utf8_out;
  std::memcpy(p, ns.data(), ns.size());
  p += ns.size();
  *p++ = '\x1f';
  std::memcpy(p, key.data(), key.size());
  p += key.size();
  *p++ = '\x1f';
  std::memcpy(p, phrase.data(), phrase.size());
  p += phrase.size();
  *p = '\0';
  return static_cast<int32_t>(total);
}

void KeyboardWanderEngine::trimMemory(int level) {
  if (level >= 1) {
    opencc_.unload();
    std::vector<CharReadingEntry>().swap(char_readings_);
    reading_index_built_ = false;
  }
  if (level >= 2 && user_db_) {
    user_db_->clearMemoryCache();
  }
  if (level >= 2 && composite_lm_) {
    // Wipe user phrases & release hash buckets directly without triggering refreshComposingIfActive(),
    // which would otherwise allocate and lazily reload OpenCC from disk under low-memory pressure.
    composite_lm_->clearUserPhrases();
  }
  if (level >= 2 && zhuyin_syllable_index_built_) {
    std::vector<ZhuyinSyllableEntry>().swap(zhuyin_syllables_);
    zhuyin_syllable_index_built_ = false;
  }
}

std::string KeyboardWanderEngine::maybeConvertOutput(const std::string& text) {
  if (opencc_.mode() == FK_OPENCC_OFF) return text;
  return opencc_.convert(text);
}

void KeyboardWanderEngine::applySingleCharToState(char ch, uint32_t flags) {
  raw_ascii_.push_back(ch);

  if (flags & FK_FLAG_ENGLISH_MODE) {
    english_mode_active_ = true;
    if (flags & FK_FLAG_NO_AUTO_CORRECT) no_auto_correct_ = true;
    shorthand_eligible_ = false;
    track_a_broken_ = true;
    return;
  }
  if (flags & FK_FLAG_PINYIN_MODE) {
    pinyin_mode_active_ = true;
    if (flags & FK_FLAG_NO_MIXED_ENGLISH) no_mixed_english_ = true;
    shorthand_eligible_ = false;
    track_a_broken_ = true;
    return;
  }
  if (flags & FK_FLAG_NO_MIXED_ENGLISH) {
    no_mixed_english_ = true;
  }
  if (flags & FK_FLAG_NO_TONELESS_SHORTHAND) {
    no_toneless_shorthand_ = true;
    shorthand_eligible_ = false;
    toneless_broken_ = true;
    toneless_buf_.clear();
    toneless_initials_.clear();
    toneless_syllables_.clear();
  }
  if (flags & FK_FLAG_NO_ORDER_TOLERANCE) {
    no_order_tolerance_ = true;
  }
  if (flags & FK_FLAG_NO_SEGMENT_EDIT) {
    no_segment_edit_ = true;
    segment_cursor_active_ = false;
  }
  if (flags & FK_FLAG_NO_FIRST_SYMBOL_ASSOC) {
    no_first_symbol_assoc_ = true;
  }
  const uint32_t req_repair = (flags & FK_FLAG_REPAIR_LEVEL_MASK) >> FK_FLAG_REPAIR_LEVEL_SHIFT;
  if (req_repair <= FK_ZHUYIN_REPAIR_AGGRESSIVE) {
    neighbor_repair_level_ = req_repair;
  }

  const size_t cur_key_idx = key_history_.empty() ? 0u : (key_history_.size() - 1u);

  char lower_ch = static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));
  const bool is_standard_daqian = (zhuyin_layout_ == FK_ZHUYIN_STANDARD);
  uint8_t sym_id = is_standard_daqian ? ShorthandEngine::daqianKeyToSymbolId(lower_ch) : 0u;
  bool is_tone = is_standard_daqian ? ShorthandEngine::isDaqianToneKey(lower_ch) : false;

  if (is_standard_daqian && !is_tone && !reading_buf_.isEmpty() && !any_reverse_seen_) {
    auto cur_comps = Formosa::Mandarin::BopomofoKeyboardLayout::StandardLayout()->keyToComponents(lower_ch);
    if (!cur_comps.empty()) {
      Formosa::Mandarin::BPMF cur_b = reading_buf_.syllable();
      Formosa::Mandarin::BPMF in_b(cur_comps[0]);
      if (!cur_b.isOverlappingWith(in_b) && isComponentReverse(cur_b, in_b) &&
          hasAnyTonedMandarinUnigram(lm_, cur_b + in_b)) {
        any_reverse_seen_ = true;
      }
    }
  }

  // Track B: Shorthand eligibility (Daqian 41-key non-tone Bopomofo symbol keys)
  if (is_standard_daqian && sym_id > 0 && shorthand_eligible_ &&
      shorthand_syms_.size() < ShorthandEngine::kMaxSyllables) {
    shorthand_syms_.push_back(sym_id);
  } else {
    shorthand_eligible_ = false;
  }
  if (!is_standard_daqian || is_tone) {
    if (is_tone) any_tone_typed_ = true;
    shorthand_eligible_ = false;
    toneless_broken_ = true;
    toneless_buf_.clear();
    toneless_initials_.clear();
    toneless_syllables_.clear();
  }

  // Track B2-helper: Toneless multi-syllable segmentation (preserves FULL toneless syllables like
  // ㄕㄥ + ㄉㄢ AND their leading symbols so toneless typing matches exact syllables first!)
  if (is_standard_daqian && !any_tone_typed_ && !toneless_broken_) {
    if (sym_id == 0 || !toneless_buf_.isValidKey(lower_ch)) {
      toneless_broken_ = true;
      toneless_buf_.clear();
      toneless_initials_.clear();
      toneless_syllables_.clear();
    } else {
      auto t_comps = toneless_buf_.keyboardLayout()->keyToComponents(lower_ch);
      if (!t_comps.empty() && !toneless_buf_.isEmpty()) {
        Formosa::Mandarin::BPMF incoming(t_comps[0]);
        Formosa::Mandarin::BPMF cur = toneless_buf_.syllable();
        bool overlaps = cur.isOverlappingWith(incoming);
        bool reverses =
            (incoming.hasConsonant() && (cur.hasMiddleVowel() || cur.hasVowel())) ||
            (incoming.hasMiddleVowel() && cur.hasVowel());
        if (overlaps || reverses) {
          std::string prev = toneless_buf_.composedString();
          if (prev.size() >= 3 && toneless_initials_.size() < ShorthandEngine::kMaxSyllables) {
            toneless_syllables_.push_back(prev);
            static const char* kSyms37[37] = {
                "ㄅ","ㄆ","ㄇ","ㄈ","ㄉ","ㄊ","ㄋ","ㄌ","ㄍ","ㄎ","ㄏ",
                "ㄐ","ㄑ","ㄒ","ㄓ","ㄔ","ㄕ","ㄖ","ㄗ","ㄘ","ㄙ",
                "ㄧ","ㄨ","ㄩ","ㄚ","ㄛ","ㄜ","ㄝ","ㄞ","ㄟ","ㄠ","ㄡ",
                "ㄢ","ㄣ","ㄤ","ㄥ","ㄦ"
            };
            std::string first_sym = prev.substr(0, 3);
            for (uint8_t id = 1; id <= 37; ++id) {
              if (first_sym == kSyms37[id - 1]) {
                toneless_initials_.push_back(id);
                break;
              }
            }
          }
          toneless_buf_.clear();
        }
      }
      toneless_buf_.combineKey(lower_ch);
    }
  }

  // Track A: Full-syllable McBopomofo DAG
  if (!track_a_broken_) {
    if (!reading_buf_.isValidKey(lower_ch)) {
      track_a_broken_ = true;
      reading_buf_.clear();
      grid_->clear();
      cur_syl_key_indices_.clear();
      grid_syl_key_indices_.clear();
    } else {
      // On Standard Daqian 41-key, every key maps to 1 unambiguous component, so overlapping/reversing
      // components immediately signal a Tone-1 auto-commit of the previous syllable.
      // On 26-key layouts (ETen26 / Hsu), a single key like 'n' (ㄋ/ㄣ) or 'h' (ㄏ/ㄛ) temporarily resolves
      // to a vowel until the following key re-parses the syllable inside BopomofoReadingBuffer::combineKey(),
      // and syllables terminate explicitly on tone keys or Space (1st tone).
      auto comps = reading_buf_.keyboardLayout()->keyToComponents(lower_ch);
      if (is_standard_daqian && !comps.empty() && !reading_buf_.isEmpty()) {
        Formosa::Mandarin::BPMF incoming(comps[0]);
        Formosa::Mandarin::BPMF cur = reading_buf_.syllable();
        bool overlaps = cur.isOverlappingWith(incoming);
        bool reverses =
            (incoming.hasConsonant() && (cur.hasMiddleVowel() || cur.hasVowel())) ||
            (incoming.hasMiddleVowel() && cur.hasVowel());
        if (overlaps || reverses) {
          // If current syllable is already a REAL standalone Tone-1 Mandarin syllable, auto-commit!
          std::string cur_reading = reading_buf_.composedString();
          if (hasRealMandarinUnigram(lm_, cur, cur_reading)) {
            grid_->insertReading(cur_reading);
            grid_syl_key_indices_.push_back(cur_syl_key_indices_);
            cur_syl_key_indices_.clear();
            reading_buf_.clear();
          } else {
            // Cannot form a valid full syllable (e.g. bare 'ㄋ' followed by 'ㄕ')
            track_a_broken_ = true;
            reading_buf_.clear();
            grid_->clear();
            cur_syl_key_indices_.clear();
            grid_syl_key_indices_.clear();
          }
        }
      }

      if (!track_a_broken_) {
        reading_buf_.combineKey(lower_ch);
        cur_syl_key_indices_.push_back(cur_key_idx);
        if (raw_ascii_.size() == 1 && first_bopomofo_sym_.empty() && !reading_buf_.isEmpty()) {
          std::string comp = reading_buf_.composedString();
          if (comp.size() >= 3 && isRawBopomofoGlyph(comp.substr(0, 3))) {
            first_bopomofo_sym_ = comp.substr(0, 3);
          }
        }
        if (reading_buf_.hasToneMarker()) {
          if (reading_buf_.hasToneMarkerOnly()) {
            track_a_broken_ = true;
            reading_buf_.clear();
            grid_->clear();
            cur_syl_key_indices_.clear();
            grid_syl_key_indices_.clear();
            if (!replaying_buffer_) {
              invalid_syllable_alert_ = true;
            }
          } else {
            std::string reading = reading_buf_.composedString();
            if (hasRealMandarinUnigram(lm_, reading_buf_.syllable(), reading)) {
              any_tone_typed_ = true;
              grid_->insertReading(reading);
              grid_syl_key_indices_.push_back(cur_syl_key_indices_);
              cur_syl_key_indices_.clear();
              reading_buf_.clear();
            } else {
              size_t fix_idx = 0u;
              char fix_ch = '\0';
              std::string fix_reading;
              if (!replaying_buffer_ && is_standard_daqian &&
                  neighbor_repair_level_ >= FK_ZHUYIN_REPAIR_CONSERVATIVE &&
                  tryDeadEndNeighborRepair(/*triggered_by_space=*/false, &fix_idx, &fix_ch,
                                           &fix_reading)) {
                std::vector<SegmentOverride> saved_ov = segment_overrides_;
                key_history_[fix_idx].keycode = static_cast<uint32_t>(static_cast<unsigned char>(fix_ch));
                replayBuffer();
                segment_overrides_ = std::move(saved_ov);
                applySavedOverridesToGrid();
                neighbor_repaired_ = true;
              } else {
                track_a_broken_ = true;
                reading_buf_.clear();
                grid_->clear();
                cur_syl_key_indices_.clear();
                grid_syl_key_indices_.clear();
                if (!replaying_buffer_) {
                  invalid_syllable_alert_ = true;
                }
              }
            }
          }
        }
      }
    }
  }
}

bool KeyboardWanderEngine::tryDeadEndNeighborRepair(bool triggered_by_space,
                                                    size_t* out_key_idx,
                                                    char* out_replacement_ch,
                                                    std::string* out_repaired_reading) const {
  if (!lm_ || !grid_ || zhuyin_layout_ != FK_ZHUYIN_STANDARD || cur_syl_key_indices_.empty()) {
    return false;
  }
  const auto* layout = Formosa::Mandarin::BopomofoKeyboardLayout::StandardLayout();
  const size_t n = cur_syl_key_indices_.size();
  if (n > 4u) return false;

  std::string prev_grid_reading;
  if (grid_->length() > 0u) {
    const auto& rs = grid_->readings();
    if (!rs.empty()) prev_grid_reading = rs.back();
  }

  bool found = false;
  float best_total = -1e9f;
  size_t best_key_idx = 0u;
  char best_ch = '\0';
  std::string best_reading;

  for (size_t pos = 0; pos < n; ++pos) {
    const size_t h_idx = cur_syl_key_indices_[pos];
    if (h_idx >= key_history_.size()) continue;
    const auto& rec = key_history_[h_idx];
    if (rec.event_type != FK_KEY_CHAR) continue;
    const char orig_ch = static_cast<char>(std::tolower(static_cast<unsigned char>(rec.keycode)));
    float orig_col = 0.0f;
    float orig_row = 0.0f;
    if (!findDaqianGridPos(orig_ch, &orig_col, &orig_row)) continue;
    const bool orig_is_tone = ShorthandEngine::isDaqianToneKey(orig_ch);

    for (const auto& cand : kDaqianGrid) {
      if (cand.key == orig_ch) continue;
      const float dc = cand.col - orig_col;
      const float dr = cand.row - orig_row;
      const float grid_dist = std::sqrt(dc * dc + dr * dr);
      if (grid_dist > 1.45f) continue;

      const bool cand_is_tone = ShorthandEngine::isDaqianToneKey(cand.key);
      if (triggered_by_space) {
        if (cand_is_tone || orig_is_tone) continue;
      } else {
        // Non-tone key cannot turn into a tone key mid-syllable; tone key may become non-tone ONLY if last key.
        if (!orig_is_tone && cand_is_tone) continue;
        if (orig_is_tone && !cand_is_tone && pos + 1u != n) continue;
      }

      // Replay this single syllable with cand.key substituted at position `pos`
      Formosa::Mandarin::BopomofoReadingBuffer probe(layout);
      bool seq_ok = true;
      for (size_t k = 0; k < n; ++k) {
        char kc = (k == pos)
                      ? cand.key
                      : static_cast<char>(std::tolower(
                            static_cast<unsigned char>(key_history_[cur_syl_key_indices_[k]].keycode)));
        if (!probe.isValidKey(kc)) {
          seq_ok = false;
          break;
        }
        auto comps = layout->keyToComponents(kc);
        if (!comps.empty() && !probe.isEmpty()) {
          Formosa::Mandarin::BPMF incoming(comps[0]);
          Formosa::Mandarin::BPMF cur = probe.syllable();
          if (cur.isOverlappingWith(incoming) || isComponentReverse(cur, incoming)) {
            seq_ok = false;
            break;
          }
        }
        probe.combineKey(kc);
      }
      if (!seq_ok || probe.isEmpty() || probe.hasToneMarkerOnly()) continue;

      const std::string r = probe.composedString();
      bool lm_ok = false;
      float lm_sc = -1e9f;
      if (triggered_by_space || probe.hasToneMarker()) {
        lm_sc = bestRealUnigramScore(lm_, probe.syllable(), r, &lm_ok);
      } else {
        // Tone key accidentally tapped instead of adjacent medial/vowel (e.g. ㄒ˙ -> ㄒㄧ)
        lm_sc = bestAnyTonedUnigramScore(lm_, probe.syllable(), &lm_ok);
      }
      if (!lm_ok) continue;

      float ctx_bonus = 0.0f;
      if (!prev_grid_reading.empty() && (triggered_by_space || probe.hasToneMarker())) {
        auto pair_unis = lm_->getUnigrams(prev_grid_reading + "-" + r);
        for (const auto& u : pair_unis) {
          if (!isRawBopomofoGlyph(u.value())) {
            ctx_bonus = 2.5f;
            break;
          }
        }
      }

      float coord_bonus = 0.0f;
      if (rec.has_coords && orig_row < 4.0f) {
        const float expected_x = (orig_col + 0.5f) / 10.0f;
        const float expected_y = (orig_row + 0.5f) / 5.0f;
        const float touch_err = std::fabs(rec.norm_x - expected_x) + std::fabs(rec.norm_y - expected_y);
        if (touch_err <= 0.16f) {
          const float cx = (cand.col + 0.5f) / 10.0f;
          const float cy = (cand.row < 4.0f) ? ((cand.row + 0.5f) / 5.0f) : 0.90f;
          const float dx = (rec.norm_x - cx) * 10.0f;
          const float dy = (rec.norm_y - cy) * 5.0f;
          const float touch_d = std::sqrt(dx * dx + dy * dy);
          coord_bonus = (1.5f - touch_d) * 0.6f;
        }
      }

      // Strongly prefer cardinal (1.0) neighbors over diagonal (1.414) neighbors
      const float total = lm_sc - grid_dist * 1.8f + ctx_bonus + coord_bonus;
      if (!found || total > best_total) {
        found = true;
        best_total = total;
        best_key_idx = h_idx;
        best_ch = cand.key;
        best_reading = r;
      }
    }
  }

  if (!found) return false;
  if (out_key_idx) *out_key_idx = best_key_idx;
  if (out_replacement_ch) *out_replacement_ch = best_ch;
  if (out_repaired_reading) *out_repaired_reading = std::move(best_reading);
  return true;
}

bool KeyboardWanderEngine::evaluateContextualNeighborRepair(double base_score,
                                                            const std::string& base_sentence,
                                                            std::string* out_sentence,
                                                            double* out_score) const {
  if (!base_lm_ || !grid_ || zhuyin_layout_ != FK_ZHUYIN_STANDARD ||
      neighbor_repair_level_ < FK_ZHUYIN_REPAIR_BALANCED) {
    return false;
  }
  const size_t n_syl = grid_->length();
  if (n_syl < 2u || n_syl > 24u || grid_syl_key_indices_.size() != n_syl) return false;

  const bool is_aggressive = (neighbor_repair_level_ >= FK_ZHUYIN_REPAIR_AGGRESSIVE);
  const float max_dist = is_aggressive ? 1.45f : 1.05f;
  const double min_delta_multichar = is_aggressive ? 1.6 : 3.0;
  const double min_delta_plain = is_aggressive ? 2.6 : 1e9;
  const auto* layout = Formosa::Mandarin::BopomofoKeyboardLayout::StandardLayout();
  const auto& base_readings = grid_->readings();

  // Probe the most recently completed syllable; in Aggressive 2-syllable compounds also probe syllable 0.
  std::vector<size_t> target_syls;
  target_syls.push_back(n_syl - 1u);
  if (is_aggressive && n_syl == 2u) {
    target_syls.push_back(0u);
  }

  bool found = false;
  double best_adjusted_delta = 0.0;
  double best_raw_score = -1e9;
  std::string best_sentence;

  // Probe strictly against built-in base_lm_ (data.txt) so physical neighbor typo repair
  // only promotes genuinely high-frequency standard Mandarin phrases and NEVER falsely
  // hijacks valid typed input into adjacent-key personal/imported phrases.
  // Baseline uses max(track_a_unigram_score, base_lm_score) so neither high-scoring personal
  // phrases nor negative DictPatch demotions / NgramTable edges can create a false delta.
  double effective_base_score = base_score;
  {
    Formosa::Gramambular2::ReadingGrid base_probe(base_lm_);
    base_probe.setReadingSeparator("-");
    bool base_ok = true;
    for (const auto& r : base_readings) {
      if (!base_probe.insertReading(r)) {
        base_ok = false;
        break;
      }
    }
    if (base_ok) {
      auto base_walk = base_probe.walk();
      if (!base_walk.nodes.empty()) {
        double base_lm_sc = 0.0;
        for (const auto& bn : base_walk.nodes) base_lm_sc += bn->score();
        if (base_lm_sc > effective_base_score) effective_base_score = base_lm_sc;
      }
    }
  }

  auto evaluateCandidateReading = [&](size_t syl_idx, const std::string& alt_reading,
                                      float dist_penalty) {
    if (alt_reading.empty() || alt_reading == base_readings[syl_idx]) return;
    Formosa::Gramambular2::ReadingGrid probe_grid(base_lm_);
    probe_grid.setReadingSeparator("-");
    for (size_t i = 0; i < n_syl; ++i) {
      probe_grid.insertReading(i == syl_idx ? alt_reading : base_readings[i]);
    }
    auto walk = probe_grid.walk();
    if (walk.nodes.empty()) return;

    std::string sent;
    double sc = 0.0;
    bool spans_target_multichar = false;
    size_t pos_acc = 0u;
    for (const auto& node : walk.nodes) {
      sent += node->value();
      sc += node->score();
      const size_t sp = node->spanningLength();
      if (sp >= 2u && syl_idx >= pos_acc && syl_idx < pos_acc + sp) {
        spans_target_multichar = true;
      }
      pos_acc += sp;
    }
    if (sent.empty() || sent == base_sentence) return;

    const double delta = sc - effective_base_score;
    const double required = spans_target_multichar ? min_delta_multichar : min_delta_plain;
    if (delta < required) return;

    const double adj_delta = delta - static_cast<double>(dist_penalty);
    if (!found || adj_delta > best_adjusted_delta) {
      found = true;
      best_adjusted_delta = adj_delta;
      best_raw_score = sc;
      best_sentence = std::move(sent);
    }
  };

  for (size_t syl_idx : target_syls) {
    const auto& key_indices = grid_syl_key_indices_[syl_idx];
    if (key_indices.empty() || key_indices.size() > 5u) continue;

    // Separate pure Bopomofo char keys from trailing Space (Tone 1)
    std::vector<char> syl_chars;
    bool has_explicit_tone = false;
    for (size_t h_idx : key_indices) {
      if (h_idx >= key_history_.size()) continue;
      const auto& rec = key_history_[h_idx];
      if (rec.event_type == FK_KEY_CHAR) {
        char lc = static_cast<char>(std::tolower(static_cast<unsigned char>(rec.keycode)));
        if (ShorthandEngine::isDaqianToneKey(lc)) has_explicit_tone = true;
        syl_chars.push_back(lc);
      }
    }
    if (syl_chars.empty()) continue;

    // 1. Single-key physical neighbor swaps on non-tone (and in Aggressive, tone) keys
    for (size_t pos = 0; pos < syl_chars.size(); ++pos) {
      const char orig_ch = syl_chars[pos];
      const bool orig_is_tone = ShorthandEngine::isDaqianToneKey(orig_ch);
      if (orig_is_tone && !is_aggressive) continue;

      float orig_col = 0.0f;
      float orig_row = 0.0f;
      if (!findDaqianGridPos(orig_ch, &orig_col, &orig_row)) continue;

      for (const auto& cand : kDaqianGrid) {
        if (cand.key == orig_ch) continue;
        const float dc = cand.col - orig_col;
        const float dr = cand.row - orig_row;
        const float grid_dist = std::sqrt(dc * dc + dr * dr);
        if (grid_dist > max_dist) continue;

        const bool cand_is_tone = ShorthandEngine::isDaqianToneKey(cand.key);
        if (orig_is_tone != cand_is_tone) continue;

        Formosa::Mandarin::BopomofoReadingBuffer probe(layout);
        bool ok = true;
        for (size_t k = 0; k < syl_chars.size(); ++k) {
          char kc = (k == pos) ? cand.key : syl_chars[k];
          if (!probe.isValidKey(kc)) {
            ok = false;
            break;
          }
          auto comps = layout->keyToComponents(kc);
          if (!comps.empty() && !probe.isEmpty()) {
            Formosa::Mandarin::BPMF incoming(comps[0]);
            Formosa::Mandarin::BPMF cur = probe.syllable();
            if (cur.isOverlappingWith(incoming) || isComponentReverse(cur, incoming)) {
              ok = false;
              break;
            }
          }
          probe.combineKey(kc);
        }
        if (!ok || probe.isEmpty() || probe.hasToneMarkerOnly()) continue;
        std::string r = probe.composedString();
        if (!hasRealMandarinUnigram(base_lm_, probe.syllable(), r)) continue;
        evaluateCandidateReading(syl_idx, r, (grid_dist - 1.0f) * 0.8f);
      }
    }

    // 2. In Aggressive mode, also allow adjacent tone substitution on Tone-1 (Space) -> ˇ/ˋ/ˊ/˙
    if (is_aggressive && !has_explicit_tone) {
      Formosa::Mandarin::BopomofoReadingBuffer base_probe(layout);
      bool ok = true;
      for (char kc : syl_chars) {
        if (!base_probe.isValidKey(kc)) {
          ok = false;
          break;
        }
        base_probe.combineKey(kc);
      }
      if (ok && !base_probe.isEmpty()) {
        static constexpr char kToneKeys[4] = {'3', '4', '6', '7'};
        for (char tk : kToneKeys) {
          Formosa::Mandarin::BopomofoReadingBuffer tp = base_probe;
          tp.combineKey(tk);
          std::string r = tp.composedString();
          if (hasRealMandarinUnigram(base_lm_, tp.syllable(), r)) {
            evaluateCandidateReading(syl_idx, r, 0.35f);
          }
        }
      }
    }
  }

  if (!found) return false;
  if (out_sentence) *out_sentence = std::move(best_sentence);
  if (out_score) *out_score = best_raw_score;
  return true;
}

void KeyboardWanderEngine::evaluateHalfTonedRescue(
    double base_score, bool base_has_multichar, const std::string& base_sentence,
    std::vector<CandItem>* out_cands) const {
  if (!out_cands || !lm_ || zhuyin_layout_ != FK_ZHUYIN_STANDARD ||
      no_toneless_shorthand_ || !any_tone_typed_ || key_history_.empty() ||
      segment_cursor_active_ || !segment_overrides_.empty()) {
    return;
  }

  // Segment key_history_ into Bopomofo syllables, tracking which syllables had an explicit
  // tone key or Space (Tone-1) vs. omitted tone (auto-split on next syllable start).
  // Works both when Track A succeeded with Tone-1 auto-commit (e.g. ㄨㄛㄕˋ -> 窩事) AND when
  // Track A broke because an untoned syllable has no Tone-1 Mandarin char (e.g. ㄋㄧㄏㄠˇ -> 你好).
  const auto* layout = Formosa::Mandarin::BopomofoKeyboardLayout::StandardLayout();
  Formosa::Mandarin::BopomofoReadingBuffer seg_buf(layout);
  std::vector<std::string> base_readings;
  std::vector<size_t> untoned_idx;
  size_t explicit_toned_count = 0u;

  for (const auto& rec : key_history_) {
    if (rec.event_type == FK_KEY_SPACE) {
      if (seg_buf.isEmpty()) continue;
      if (!isStandaloneValidBopomofo(seg_buf.syllable())) return;
      base_readings.push_back(seg_buf.composedString());
      ++explicit_toned_count;
      seg_buf.clear();
      continue;
    }
    if (rec.event_type != FK_KEY_CHAR) return;
    const char lc = static_cast<char>(std::tolower(static_cast<unsigned char>(rec.keycode)));
    if (!seg_buf.isValidKey(lc)) return;
    auto comps = layout->keyToComponents(lc);
    if (comps.empty()) return;
    Formosa::Mandarin::BPMF incoming(comps[0]);

    if (incoming.hasToneMarker()) {
      if (seg_buf.isEmpty() || seg_buf.hasToneMarker()) return;
      seg_buf.combineKey(lc);
      std::string r = seg_buf.composedString();
      if (!hasRealMandarinUnigram(lm_, seg_buf.syllable(), r)) return;
      base_readings.push_back(std::move(r));
      ++explicit_toned_count;
      seg_buf.clear();
      continue;
    }

    if (!seg_buf.isEmpty()) {
      Formosa::Mandarin::BPMF cur = seg_buf.syllable();
      if (cur.isOverlappingWith(incoming) || isComponentReverse(cur, incoming)) {
        if (!isStandaloneValidBopomofo(cur) || !hasAnyTonedMandarinUnigram(lm_, cur)) return;
        untoned_idx.push_back(base_readings.size());
        base_readings.push_back(seg_buf.composedString());
        seg_buf.clear();
      }
    }
    seg_buf.combineKey(lc);
  }
  // Allow mid-syllable continuation (e.g. ㄨㄛㄕˋㄉ -> 我是ㄉ) when Track A holds the
  // completed prefix cleanly in grid_ and reading_buf_ holds the unfinished tail.
  if (!seg_buf.isEmpty() && (track_a_broken_ || base_readings.size() < 2u)) return;

  const size_t n = base_readings.size();
  if (n < 2u || n > 6u || untoned_idx.empty() || explicit_toned_count == 0u || untoned_idx.size() > 2u) {
    return;
  }

  struct RescueSpanBest {
    std::string value;
    double score = 0.0;
    bool exists = false;
    bool valid = false;
  };
  std::unordered_map<std::string, RescueSpanBest> span_cache;
  span_cache.reserve(64u);

  auto lookupSpanBest = [&](const std::string& key) -> const RescueSpanBest& {
    auto it = span_cache.find(key);
    if (it != span_cache.end()) return it->second;
    RescueSpanBest sb;
    auto unis = lm_->getUnigrams(key);
    if (!unis.empty()) {
      sb.exists = true;
      sb.value = unis[0].value();
      sb.score = unis[0].score();
      sb.valid = !sb.value.empty() && !isRawBopomofoGlyph(sb.value) &&
                 sb.value.rfind("MACRO@", 0) != 0;
    }
    return span_cache.emplace(key, std::move(sb)).first->second;
  };

  static const char* kTones[5] = {"", "ˊ", "ˇ", "ˋ", "˙"};
  std::vector<std::vector<std::string>> tone_opts(untoned_idx.size());
  for (size_t u = 0; u < untoned_idx.size(); ++u) {
    const std::string& base_r = base_readings[untoned_idx[u]];
    for (int t = 0; t < 5; ++t) {
      std::string cand_r = base_r + kTones[t];
      auto unis = lm_->getUnigrams(cand_r);
      RescueSpanBest sb;
      if (!unis.empty()) {
        sb.exists = true;
        sb.value = unis[0].value();
        sb.score = unis[0].score();
        sb.valid = !sb.value.empty() && !isRawBopomofoGlyph(sb.value) &&
                   sb.value.rfind("MACRO@", 0) != 0;
      }
      bool has_non_raw = false;
      for (const auto& uni : unis) {
        if (!isRawBopomofoGlyph(uni.value())) {
          has_non_raw = true;
          break;
        }
      }
      span_cache.emplace(cand_r, std::move(sb));
      if (has_non_raw) {
        tone_opts[u].push_back(std::move(cand_r));
      }
    }
    if (tone_opts[u].empty()) return;
  }

  const bool has_valid_base = !track_a_broken_ && !base_sentence.empty();
  const double min_delta = has_valid_base ? (base_has_multichar ? 3.0 : 1.5) : 0.0;
  std::vector<std::string> cur_readings = base_readings;
  std::unordered_set<std::string> seen_sentences;
  if (has_valid_base) seen_sentences.insert(base_sentence);

  // Fast path for 2-syllable half-toned phrases (e.g. ㄨㄛㄕˋ -> 我是, ㄋㄧㄏㄠˇ -> 你好):
  // direct LM unigram lookup with zero ReadingGrid allocation (~2 us).
  if (n == 2u && untoned_idx.size() == 1u) {
    const size_t u = untoned_idx[0];
    for (const auto& r_alt : tone_opts[0]) {
      if (has_valid_base && r_alt == base_readings[u]) continue;
      const std::string& r0 = (u == 0u) ? r_alt : base_readings[0];
      const std::string& r1 = (u == 1u) ? r_alt : base_readings[1];
      auto unis = lm_->getUnigrams(r0 + "-" + r1);
      int added = 0;
      for (const auto& uni : unis) {
        if (isRawBopomofoGlyph(uni.value()) || uni.value().rfind("MACRO@", 0) == 0) continue;
        if (has_valid_base && uni.score() <= base_score + min_delta) continue;
        if (seen_sentences.insert(uni.value()).second) {
          out_cands->push_back(CandItem{uni.value(), FK_CAND_ZHUYIN_FULL,
                                        static_cast<float>(uni.score())});
          if (++added >= 4) break;
        }
      }
    }
    std::sort(out_cands->begin(), out_cands->end(),
              [](const CandItem& a, const CandItem& b) { return a.score > b.score; });
    return;
  }

  // Exact stack-allocated Viterbi DP over cur_readings[0..n-1] (n <= 6 < kMaximumSpanLength=8,
  // zero overrides) backed by span_cache: mathematically identical to ReadingGrid::walk(),
  // eliminating up to 25 heap ReadingGrid rebuilds, shared_ptr<Node> churn, and clock syscalls.
  std::string span_key;
  span_key.reserve(48u);
  auto evalCurrentReadings = [&]() {
    if (has_valid_base) {
      bool changed = false;
      for (size_t u : untoned_idx) {
        if (cur_readings[u] != base_readings[u]) {
          changed = true;
          break;
        }
      }
      if (!changed) return;
    }

    double dp[7];
    int back_idx[7];
    const RescueSpanBest* back_span[7];
    dp[0] = 0.0;
    back_idx[0] = -1;
    back_span[0] = nullptr;
    for (size_t i = 1u; i <= n; ++i) {
      dp[i] = -std::numeric_limits<double>::infinity();
      back_idx[i] = -1;
      back_span[i] = nullptr;
    }

    for (size_t i = 0u; i < n; ++i) {
      if (!std::isfinite(dp[i])) continue;
      span_key.clear();
      for (size_t span_len = 1u; i + span_len <= n; ++span_len) {
        if (span_len > 1u) span_key.push_back('-');
        span_key.append(cur_readings[i + span_len - 1u]);
        const RescueSpanBest& sb = lookupSpanBest(span_key);
        if (!sb.exists) continue;
        const double cand_score = dp[i] + sb.score;
        if (cand_score > dp[i + span_len]) {
          dp[i + span_len] = cand_score;
          back_idx[i + span_len] = static_cast<int>(i);
          back_span[i + span_len] = &sb;
        }
      }
    }

    if (back_idx[n] < 0 || !std::isfinite(dp[n])) return;
    if (has_valid_base && dp[n] <= base_score + min_delta) return;

    // Reconstruct path in reverse into fixed stack arrays (max 6 segments).
    size_t seg_pos[6];
    size_t seg_len[6];
    const RescueSpanBest* seg_sb[6];
    size_t seg_count = 0u;
    for (size_t curr = n; curr > 0u;) {
      const int prev = back_idx[curr];
      if (prev < 0 || !back_span[curr] || seg_count >= 6u) return;
      const RescueSpanBest* sb = back_span[curr];
      if (!sb->valid) return;
      seg_pos[seg_count] = static_cast<size_t>(prev);
      seg_len[seg_count] = curr - static_cast<size_t>(prev);
      seg_sb[seg_count] = sb;
      ++seg_count;
      curr = static_cast<size_t>(prev);
    }

    bool has_any_multichar = false;
    bool multichar_covers_untoned = false;
    std::string sent;
    sent.reserve(n * 3u);
    for (size_t k = seg_count; k > 0u; --k) {
      const size_t idx = k - 1u;
      sent += seg_sb[idx]->value;
      const size_t span = seg_len[idx];
      if (span >= 2u) {
        has_any_multichar = true;
        const size_t pos = seg_pos[idx];
        for (size_t u : untoned_idx) {
          if (u >= pos && u < pos + span) {
            multichar_covers_untoned = true;
            break;
          }
        }
      }
    }
    if ((has_valid_base ? !multichar_covers_untoned : !has_any_multichar) || sent.empty()) return;

    if (seen_sentences.insert(sent).second) {
      out_cands->push_back(CandItem{std::move(sent), FK_CAND_ZHUYIN_FULL,
                                    static_cast<float>(dp[n])});
    }
  };

  if (untoned_idx.size() == 1u) {
    for (const auto& r0 : tone_opts[0]) {
      cur_readings[untoned_idx[0]] = r0;
      evalCurrentReadings();
    }
  } else {
    for (const auto& r0 : tone_opts[0]) {
      cur_readings[untoned_idx[0]] = r0;
      for (const auto& r1 : tone_opts[1]) {
        cur_readings[untoned_idx[1]] = r1;
        evalCurrentReadings();
      }
    }
  }

  std::sort(out_cands->begin(), out_cands->end(),
            [](const CandItem& a, const CandItem& b) { return a.score > b.score; });
}

void KeyboardWanderEngine::replayBuffer() {
  replaying_buffer_ = true;
  struct ReplayingGuard {
    bool& flag;
    ~ReplayingGuard() { flag = false; }
  } replayingGuard{replaying_buffer_};
  std::vector<KeyRecord> saved = std::move(key_history_);
  clearComposingState();
  for (const auto& rec : saved) {
    key_history_.push_back(rec);
    if (rec.event_type == FK_KEY_CHAR) {
      applySingleCharToState(static_cast<char>(rec.keycode), rec.flags);
    } else if (rec.event_type == FK_KEY_SPACE) {
      // Space as Tone-1 delimiter inside full-syllable Bopomofo stream
      raw_ascii_.push_back(' ');
      shorthand_eligible_ = false;
      any_tone_typed_ = true;
      if (!track_a_broken_ && !reading_buf_.isEmpty()) {
        std::string r = reading_buf_.composedString();
        if (hasRealMandarinUnigram(lm_, reading_buf_.syllable(), r)) {
          cur_syl_key_indices_.push_back(key_history_.size() - 1u);
          grid_->insertReading(r);
          grid_syl_key_indices_.push_back(cur_syl_key_indices_);
          cur_syl_key_indices_.clear();
          reading_buf_.clear();
        } else {
          track_a_broken_ = true;
          reading_buf_.clear();
          grid_->clear();
          cur_syl_key_indices_.clear();
          grid_syl_key_indices_.clear();
        }
      }
    }
  }
  replaying_buffer_ = false;
}

void KeyboardWanderEngine::refreshComposingIfActive() {
  if (key_history_.empty() || replaying_buffer_) return;
  std::vector<SegmentOverride> saved_ov = segment_overrides_;
  bool was_seg_edit = segment_cursor_active_;
  size_t saved_cursor = edit_cursor_;
  replayBuffer();
  segment_overrides_ = std::move(saved_ov);
  applySavedOverridesToGrid();
  if (was_seg_edit && !track_a_broken_ && reading_buf_.isEmpty() && grid_ && grid_->length() >= 2u) {
    edit_cursor_ = std::min(saved_cursor, grid_->length() - 1u);
    segment_cursor_active_ = true;
    grid_->setCursor(edit_cursor_);
  }
  rebuildCandidates();
}

void KeyboardWanderEngine::rebuildCandidates() {
  current_candidates_.clear();
  if (raw_ascii_.empty()) return;

  std::unordered_set<std::string> seen;
  auto pushCand = [&](const std::string& text, uint32_t src, float score) {
    if (text.empty() || current_candidates_.size() >= FK_MAX_CANDIDATES) return;
    if (seen.insert(text).second) {
      current_candidates_.push_back(CandItem{text, src, score});
    }
  };

  // Explicit [EN] mode: SymSpell + raw literal.
  // Never auto-flip short <=2-char prefixes (e.g. 'fo' -> 'of') or when FK_FLAG_NO_AUTO_CORRECT is active.
  if (english_mode_active_) {
    const bool raw_leads = no_auto_correct_ || raw_ascii_.size() <= 2;
    if (raw_leads) {
      pushCand(raw_ascii_, FK_CAND_RAW_FALLBACK, 20.0f);
    }
    if (symspell_.isLoaded() && isAsciiAlphaString(raw_ascii_)) {
      SymSpellMmapEngine::Suggestion sugs[12];
      size_t n = symspell_.lookup(raw_ascii_, sugs, 12);
      const bool has_exact = (n > 0 && sugs[0].distance == 0);
      if (!has_exact && !no_auto_correct_ && raw_ascii_.size() >= 3 &&
          key_history_.size() == raw_ascii_.size() &&
          raw_ascii_.size() <= SymSpellMmapEngine::kMaxWordLen) {
        float xs[SymSpellMmapEngine::kMaxWordLen];
        float ys[SymSpellMmapEngine::kMaxWordLen];
        uint8_t valid[SymSpellMmapEngine::kMaxWordLen];
        bool any_coord = false;
        for (size_t i = 0; i < raw_ascii_.size(); ++i) {
          xs[i] = key_history_[i].norm_x;
          ys[i] = key_history_[i].norm_y;
          valid[i] = key_history_[i].has_coords;
          if (valid[i]) any_coord = true;
        }
        if (any_coord) {
          SymSpellMmapEngine::Suggestion sp_sugs[6];
          size_t sp_n = symspell_.lookupSpatialNeighbor(raw_ascii_, xs, ys, valid, sp_sugs, 6);
          for (size_t i = 0; i < sp_n; ++i) {
            std::string w = applyShiftCase(std::string(sp_sugs[i].word), raw_ascii_);
            float sc = 8.5f + static_cast<float>(sp_sugs[i].log_freq_x100) / 1000.0f;
            pushCand(w, FK_CAND_ENGLISH_FUZZY, sc);
          }
        }
      }
      for (size_t i = 0; i < n; ++i) {
        std::string w = applyShiftCase(std::string(sugs[i].word), raw_ascii_);
        uint32_t src = (sugs[i].distance == 0) ? FK_CAND_ENGLISH_EXACT : FK_CAND_ENGLISH_FUZZY;
        float sc = (sugs[i].distance == 0 ? 10.0f : 5.0f) +
                   static_cast<float>(sugs[i].log_freq_x100) / 1000.0f;
        pushCand(w, src, sc);
      }
    }
    pushCand(raw_ascii_, FK_CAND_RAW_FALLBACK, 0.0f);
    return;
  }

  // Pinyin / Double-Pinyin mode (Full Pinyin, Xiaohe, Ziranma, MSPY, Guobiao + Fuzzy Pinyin + Mixed EN)
  if (pinyin_mode_active_) {
    pinyin_segmented_preview_.clear();
    PinyinEngine::DecodeResult py_res;
    if (pinyin_.isLoaded()) {
      py_res = pinyin_.decode(raw_ascii_, pinyin_scheme_, pinyin_fuzzy_mask_);
      pinyin_segmented_preview_ = py_res.segmented_pinyin;
    }

    SymSpellMmapEngine::Suggestion en_sugs[6];
    size_t en_count = 0;
    bool has_exact_en = false;
    if (!no_mixed_english_ && symspell_.isLoaded() && isAsciiAlphaString(raw_ascii_) &&
        raw_ascii_.size() >= 2) {
      en_count = symspell_.lookup(raw_ascii_, en_sugs, 6);
      if (en_count > 0 && en_sugs[0].distance == 0) has_exact_en = true;
    }

    bool py_empty = py_res.candidates.empty();
    bool en_leads = (en_count > 0) &&
                    (py_empty || (!py_res.has_valid_full && has_exact_en && raw_ascii_.size() >= 4));
    if (en_leads) {
      for (size_t i = 0; i < en_count && i < 5; ++i) {
        std::string w = applyShiftCase(std::string(en_sugs[i].word), raw_ascii_);
        uint32_t src = (en_sugs[i].distance == 0) ? FK_CAND_ENGLISH_EXACT : FK_CAND_ENGLISH_FUZZY;
        pushCand(w, src, 8.0f - static_cast<float>(i));
      }
      for (const auto& kv : py_res.candidates) {
        pushCand(kv.first, FK_CAND_PINYIN, kv.second);
      }
    } else {
      for (const auto& kv : py_res.candidates) {
        pushCand(kv.first, FK_CAND_PINYIN, kv.second);
      }
      if (en_count > 0 && (has_exact_en || raw_ascii_.size() >= 3)) {
        for (size_t i = 0; i < en_count && i < 3; ++i) {
          std::string w = applyShiftCase(std::string(en_sugs[i].word), raw_ascii_);
          uint32_t src = (en_sugs[i].distance == 0) ? FK_CAND_ENGLISH_EXACT : FK_CAND_ENGLISH_FUZZY;
          pushCand(w, src, 3.0f - static_cast<float>(i));
        }
      }
    }

    // Apply SQLCipher-backed personal frequency boost ("py" namespace)
    if (user_db_ && !user_db_->isLearningFrozen() && current_candidates_.size() > 1) {
      struct RankedCand {
        CandItem item;
        uint32_t boost;
        size_t orig_idx;
      };
      bool any_boost = false;
      std::vector<RankedCand> ranked;
      ranked.reserve(current_candidates_.size());
      for (size_t i = 0; i < current_candidates_.size(); ++i) {
        uint32_t cnt = user_db_->querySelectionBoost("py", raw_ascii_, current_candidates_[i].text);
        if (cnt > 0) any_boost = true;
        ranked.push_back(RankedCand{std::move(current_candidates_[i]), cnt, i});
      }
      if (any_boost) {
        std::stable_sort(ranked.begin(), ranked.end(), [](const RankedCand& a, const RankedCand& b) {
          if (a.boost != b.boost) return a.boost > b.boost;
          return a.orig_idx < b.orig_idx;
        });
      }
      current_candidates_.clear();
      for (auto& r : ranked) current_candidates_.push_back(std::move(r.item));
    }

    pushCand(raw_ascii_, FK_CAND_RAW_FALLBACK, -50.0f);
    if (opencc_.mode() != FK_OPENCC_OFF && current_candidates_.size() > 1u) {
      std::unordered_set<std::string> seen_disp;
      seen_disp.reserve(current_candidates_.size());
      std::vector<CandItem> deduped;
      deduped.reserve(current_candidates_.size());
      for (auto& c : current_candidates_) {
        if (seen_disp.insert(maybeConvertOutput(c.text)).second) {
          deduped.push_back(std::move(c));
        }
      }
      current_candidates_ = std::move(deduped);
    }
    return;
  }

  // Track A: Full-syllable Zhuyin DAG
  std::string track_a_sentence;
  double track_a_total_score = -1e9;
  double track_a_unigram_score = -1e9;
  bool track_a_has_full_valid = false;
  bool track_a_has_multichar_node = false;
  bool track_a_tail_is_multichar = false;
  size_t track_a_syl_count = 0;
  bool track_a_pushed_temp = false;
  std::vector<WalkSegment> track_a_segments;
  std::vector<std::string> full_tail_cands;

  if (!track_a_broken_) {
    if (segment_cursor_active_ && !no_segment_edit_ && grid_->length() >= 2 &&
        edit_cursor_ < grid_->length()) {
      auto walk = grid_->walk();
      if (!walk.nodes.empty()) {
        size_t pos_syl = 0;
        uint32_t utf16_acc = 0;
        bool found_seg = false;
        active_walk_sentence_.clear();
        active_seg_utf16_start_ = 0;
        active_seg_utf16_end_ = 0;
        for (const auto& node : walk.nodes) {
          std::string conv_node = maybeConvertOutput(node->value());
          uint32_t seg_u16 = utf8ToUtf16Len(conv_node);
          if (!found_seg && edit_cursor_ >= pos_syl &&
              edit_cursor_ < pos_syl + node->spanningLength()) {
            active_seg_utf16_start_ = static_cast<uint16_t>(utf16_acc);
            active_seg_utf16_end_ = static_cast<uint16_t>(utf16_acc + seg_u16);
            found_seg = true;
          }
          active_walk_sentence_ += node->value();
          utf16_acc += seg_u16;
          pos_syl += node->spanningLength();
        }
        const uint16_t total_len = static_cast<uint16_t>(grid_->length());
        current_candidates_.push_back(CandItem{active_walk_sentence_, FK_CAND_ZHUYIN_FULL, 100.0f,
                                               0u, total_len, 1u, ""});
        const auto& span = grid_->spans()[edit_cursor_];
        std::unordered_set<std::string> seen_local;
        for (size_t span_len = span.maxLength(); span_len >= 1; --span_len) {
          const auto& node = span.nodeOf(span_len);
          if (!node) continue;
          const uint16_t s_start = static_cast<uint16_t>(edit_cursor_);
          const uint16_t s_end = static_cast<uint16_t>(edit_cursor_ + span_len);
          for (const auto& u : node->unigrams()) {
            const std::string& val = u.value();
            if (val.empty() || isRawBopomofoGlyph(val) || val.rfind("MACRO@", 0) == 0) continue;
            if (s_start == 0u && s_end == total_len && val == active_walk_sentence_) continue;
            std::string dedup_val = (opencc_.mode() != FK_OPENCC_OFF) ? maybeConvertOutput(val) : val;
            std::string dedup_k = dedup_val + "\x1f" + node->reading();
            if (!seen_local.insert(dedup_k).second) continue;
            uint8_t is_full = (s_start == 0u && s_end == total_len) ? 1u : 0u;
            current_candidates_.push_back(
                CandItem{val, FK_CAND_ZHUYIN_FULL, static_cast<float>(u.score()), s_start, s_end,
                         is_full, node->reading()});
            if (current_candidates_.size() >= FK_MAX_CANDIDATES) break;
          }
          if (current_candidates_.size() >= FK_MAX_CANDIDATES) break;
        }
        return;
      }
    }

    bool pushed_temp = false;
    if (!reading_buf_.isEmpty() && !no_toneless_shorthand_) {
      std::string cur = reading_buf_.composedString();
      if (hasRealMandarinUnigram(lm_, reading_buf_.syllable(), cur)) {
        grid_->insertReading(cur);
        pushed_temp = true;
      }
    }
    track_a_pushed_temp = pushed_temp;
    if (grid_->length() > 0 &&
        (reading_buf_.isEmpty() || pushed_temp || no_toneless_shorthand_ || any_tone_typed_)) {
      auto walk = grid_->walk();
      if (!walk.nodes.empty()) {
        double walk_uni_sum = 0.0;
        for (const auto& wn : walk.nodes) walk_uni_sum += wn->score();
        track_a_unigram_score = walk_uni_sum;
        std::string bi_sentence;
        std::string bi_reading_key;
        double bi_score = 0.0;
        bool bi_has_multi = false;
        bool bi_tail_multi = false;
        std::vector<std::pair<size_t, std::string>> bi_prefix_by_end;
        if (ngram_.isLoaded() && !segment_cursor_active_ && segment_overrides_.empty() &&
            grid_->length() >= 2 && grid_->length() <= 64 &&
            runBigramLatticeWalk(&bi_sentence, &bi_score, &bi_reading_key,
                                 &bi_has_multi, &bi_tail_multi, &bi_prefix_by_end)) {
          track_a_has_full_valid = true;
          track_a_sentence = std::move(bi_sentence);
          track_a_total_score = bi_score;
          track_a_syl_count = (!reading_buf_.isEmpty() && !pushed_temp)
                                   ? (grid_->length() + 1u)
                                   : grid_->length();
          track_a_has_multichar_node = bi_has_multi;
          track_a_tail_is_multichar = bi_tail_multi;
          active_walk_sentence_ = track_a_sentence;
          active_reading_key_ = std::move(bi_reading_key);
          active_seg_utf16_start_ = 0;
          active_seg_utf16_end_ = 0;
          track_a_segments.clear();
          track_a_segments.reserve(bi_prefix_by_end.size());
          for (size_t k = 1; k < bi_prefix_by_end.size(); ++k) {
            size_t prev_pos = bi_prefix_by_end[k - 1].first;
            size_t cur_pos = bi_prefix_by_end[k].first;
            const std::string& prev_txt = bi_prefix_by_end[k - 1].second;
            const std::string& cur_txt = bi_prefix_by_end[k].second;
            if (cur_pos > prev_pos && cur_txt.size() >= prev_txt.size()) {
              track_a_segments.push_back(
                  WalkSegment{prev_pos, cur_pos - prev_pos, cur_txt.substr(prev_txt.size())});
            }
          }
          auto raw_tails = grid_->candidatesAt(grid_->length());
          const size_t total_grid_len = grid_->length();
          for (const auto& c : raw_tails) {
            if (c.reading.empty()) continue;
            const size_t span_len = 1u + static_cast<size_t>(std::count(c.reading.begin(), c.reading.end(), '-'));
            if (span_len > total_grid_len) continue;
            const size_t prefix_len = total_grid_len - span_len;
            if (prefix_len == 0) {
              full_tail_cands.push_back(c.value);
            } else {
              for (const auto& kv : bi_prefix_by_end) {
                if (kv.first == prefix_len) {
                  full_tail_cands.push_back(kv.second + c.value);
                  break;
                }
              }
            }
            if (full_tail_cands.size() >= 24) break;
          }
        } else {
        track_a_has_full_valid = true;
        track_a_total_score = 0.0;
        track_a_syl_count = (!reading_buf_.isEmpty() && !pushed_temp)
                                 ? (grid_->length() + 1u)
                                 : grid_->length();
        track_a_tail_is_multichar = (walk.nodes.back()->spanningLength() >= 2);
        std::vector<std::pair<size_t, std::string>> prefix_by_end;
        prefix_by_end.emplace_back(0, "");
        size_t pos_acc = 0;
        track_a_segments.clear();
        track_a_segments.reserve(walk.nodes.size());
        for (const auto& node : walk.nodes) {
          track_a_segments.push_back(WalkSegment{pos_acc, node->spanningLength(), node->value()});
          track_a_sentence += node->value();
          track_a_total_score += node->score();
          pos_acc += node->spanningLength();
          prefix_by_end.emplace_back(pos_acc, track_a_sentence);
          if (node->spanningLength() >= 2) {
            track_a_has_multichar_node = true;
          }
        }
        active_walk_sentence_ = track_a_sentence;
        active_reading_key_.clear();
        for (const auto& node : walk.nodes) {
          const std::string nr = node->reading();
          if (nr.empty()) continue;
          if (!active_reading_key_.empty()) active_reading_key_.push_back('-');
          active_reading_key_ += nr;
        }
        active_seg_utf16_start_ = 0;
        active_seg_utf16_end_ = 0;
        auto raw_tails = grid_->candidatesAt(grid_->length());
        const size_t total_grid_len = grid_->length();
        for (const auto& c : raw_tails) {
          if (c.reading.empty()) continue;
          const size_t span_len = 1u + static_cast<size_t>(std::count(c.reading.begin(), c.reading.end(), '-'));
          if (span_len > total_grid_len) continue;
          const size_t prefix_len = total_grid_len - span_len;
          if (prefix_len == 0) {
            full_tail_cands.push_back(c.value);
          } else {
            for (const auto& kv : prefix_by_end) {
              if (kv.first == prefix_len) {
                full_tail_cands.push_back(kv.second + c.value);
                break;
              }
            }
          }
          if (full_tail_cands.size() >= 24) break;
        }
        }
      }
    } else {
      // Preserve single toneless reading (e.g. ㄌㄞ/賴, ㄌㄧㄤ/梁, ㄌㄩ/呂, ㄇㄧㄣ/民 which have no Tone-1 char)
      // so committing directly from toneless_cands can still resolve canonical zh_syl/zh_ctx reading.
      active_walk_sentence_.clear();
      active_reading_key_ = reading_buf_.isEmpty() ? "" : reading_buf_.composedString();
      active_seg_utf16_start_ = 0;
      active_seg_utf16_end_ = 0;
    }
    if (pushed_temp) {
      grid_->deleteReadingBeforeCursor();
    }
  } else {
    active_walk_sentence_.clear();
    active_reading_key_.clear();
    if (!reading_buf_.isEmpty()) {
      active_reading_key_ = reading_buf_.composedString();
    }
    active_seg_utf16_start_ = 0;
    active_seg_utf16_end_ = 0;
  }

  track_r_won_top1_ = false;
  strong_toneless_suppressed_track_r_ = false;
  track_r_reading_display_.clear();
  TrackRResult track_r;
  if (zhuyin_layout_ == FK_ZHUYIN_STANDARD && !no_order_tolerance_ && any_reverse_seen_ &&
      !segment_cursor_active_) {
    track_r = evaluateTrackR();
  }

  // Track B: Shorthand initial-code matches (only when no tone typed and >= 2 symbols)
  // Supports direct phrase lookup AND 2-part compositional fallback (e.g. ㄋ+ㄕㄅㄕ -> 你是不是, ㄧㄍ+ㄎㄧ -> 應該可以).
  std::vector<CandItem> sh_cands;
  if (!no_toneless_shorthand_ && shorthand_.isLoaded() && shorthand_eligible_ && !any_tone_typed_ &&
      shorthand_syms_.size() >= 2) {
    ShorthandEngine::Hit sh_hits[16];
    size_t sh_count =
        shorthand_.lookup(shorthand_syms_.data(), shorthand_syms_.size(), sh_hits, 16);
    for (size_t i = 0; i < sh_count; ++i) {
      sh_cands.push_back(
          CandItem{std::string(sh_hits[i].phrase), FK_CAND_ZHUYIN_SHORTHAND, sh_hits[i].score});
    }
    // 2-part compositional shorthand when len >= 3 and direct hits are sparse
    if (shorthand_syms_.size() >= 3 && sh_cands.size() < 6) {
      size_t n = shorthand_syms_.size();
      std::vector<CandItem> composed;
      for (size_t split = 1; split < n; ++split) {
        ShorthandEngine::Hit left[6], right[6];
        size_t max_l = (split == 1) ? 5 : 2;
        size_t max_r = (n - split == 1) ? 5 : 2;
        size_t nl = shorthand_.lookup(shorthand_syms_.data(), split, left, max_l);
        size_t nr = shorthand_.lookup(shorthand_syms_.data() + split, n - split, right, max_r);
        if (nl == 0 || nr == 0) continue;
        // Prefer splits containing at least one multi-char phrase (>=2 chars)
        float split_bonus = (split >= 2 && (n - split) >= 2) ? 0.5f : 0.0f;
        for (size_t i = 0; i < nl; ++i) {
          for (size_t j = 0; j < nr; ++j) {
            std::string merged;
            merged.reserve(left[i].phrase.size() + right[j].phrase.size());
            merged.append(left[i].phrase);
            merged.append(right[j].phrase);
            float sc = left[i].score + right[j].score + split_bonus - 0.5f;
            composed.push_back(CandItem{std::move(merged), FK_CAND_ZHUYIN_SHORTHAND, sc});
          }
        }
      }
      std::sort(composed.begin(), composed.end(),
                [](const CandItem& a, const CandItem& b) { return a.score > b.score; });
      for (const auto& c : composed) {
        sh_cands.push_back(c);
        if (sh_cands.size() >= 12) break;
      }
    }
  }

  // Track B2: Toneless smart prediction BEFORE tone keys are typed!
  // 1) Single syllable without tone yet (e.g. ㄨㄛ -> 我/喔/握/窩, ㄋㄧ -> 你/呢, ㄕ -> 是/時/事):
  //    merge all 5 tones sorted by McBopomofo frequency so common words appear #1 immediately!
  // 2) Multi-syllable toneless with full/partial rhymes (e.g. ㄕㄥㄉㄢ -> 聖誕/生蛋, ㄕㄥㄉ -> 生的/聖誕/生動/省電,
  //    ㄕㄥㄉㄢㄐㄧㄝ -> 聖誕節, ㄋㄧㄏㄠ -> 你好, ㄕㄣㄇㄜ -> 什麼):
  //    match exact McBopomofo toneless multi-syllable readings + Viterbi DP + syllable-verified shorthand!
  std::vector<CandItem> toneless_cands;
  bool has_exact_toneless_phrase = false;
  bool has_verified_multi_toneless = false;
  if (!any_tone_typed_ && !no_toneless_shorthand_) {
    static const char* kTones[5] = {"", "ˊ", "ˇ", "ˋ", "˙"};
    if (!track_a_broken_ && grid_->length() == 0 && !reading_buf_.isEmpty() && !reading_buf_.hasToneMarker()) {
      std::string base = reading_buf_.composedString();
      std::unordered_set<std::string> seen_tl;
      for (int t = 0; t < 5; ++t) {
        std::string r = base + kTones[t];
        auto unis = lm_->getUnigrams(r);
        for (const auto& u : unis) {
          if (isRawBopomofoGlyph(u.value())) continue;
          if (seen_tl.insert(u.value()).second) {
            toneless_cands.push_back(
                CandItem{u.value(), FK_CAND_ZHUYIN_FULL, static_cast<float>(u.score())});
          }
        }
      }
      if (shorthand_.isLoaded() && shorthand_syms_.size() == 1) {
        ShorthandEngine::Hit s1[8];
        size_t n1 = shorthand_.lookup(shorthand_syms_.data(), 1, s1, 8);
        for (size_t i = 0; i < n1; ++i) {
          std::string p(s1[i].phrase);
          if (seen_tl.insert(p).second) {
            toneless_cands.push_back(CandItem{std::move(p), FK_CAND_ZHUYIN_SHORTHAND, s1[i].score - 0.5f});
          }
        }
      }
      std::sort(toneless_cands.begin(), toneless_cands.end(),
                [](const CandItem& a, const CandItem& b) { return a.score > b.score; });
    } else if (!toneless_broken_) {
      std::vector<std::string> syls = toneless_syllables_;
      std::vector<uint8_t> syl_initials = toneless_initials_;
      if (!toneless_buf_.isEmpty()) {
        std::string cur_tl = toneless_buf_.composedString();
        if (cur_tl.size() >= 3) {
          syls.push_back(cur_tl);
          static const char* kSyms[37] = {
              "ㄅ","ㄆ","ㄇ","ㄈ","ㄉ","ㄊ","ㄋ","ㄌ","ㄍ","ㄎ","ㄏ",
              "ㄐ","ㄑ","ㄒ","ㄓ","ㄔ","ㄕ","ㄖ","ㄗ","ㄘ","ㄙ",
              "ㄧ","ㄨ","ㄩ","ㄚ","ㄛ","ㄜ","ㄝ","ㄞ","ㄟ","ㄠ","ㄡ",
              "ㄢ","ㄣ","ㄤ","ㄥ","ㄦ"
          };
          std::string first_sym = cur_tl.substr(0, 3);
          for (uint8_t id = 1; id <= 37; ++id) {
            if (first_sym == kSyms[id - 1]) {
              syl_initials.push_back(id);
              break;
            }
          }
        }
      }

      const size_t n_syl = syls.size();
      bool has_multi_sym = false;
      for (const auto& s : syls) {
        if (s.size() > 3) {
          has_multi_sym = true;
          break;
        }
      }

      if (n_syl >= 2 && has_multi_sym && n_syl <= ShorthandEngine::kMaxSyllables) {
        struct ToneOption {
          std::string reading;
          std::string best_char;
          float best_score;
        };
        std::vector<std::vector<ToneOption>> syl_tones(n_syl);
        std::vector<std::unordered_set<std::string>> valid_chars(n_syl);
        bool all_complete = true;

        for (size_t i = 0; i < n_syl; ++i) {
          for (int t = 0; t < 5; ++t) {
            std::string r = syls[i] + kTones[t];
            auto unis = lm_->getUnigrams(r);
            std::string best_c;
            float best_sc = -1e9f;
            for (const auto& u : unis) {
              if (isRawBopomofoGlyph(u.value())) continue;
              if (syls[i].size() > 3) {
                valid_chars[i].insert(u.value());
              }
              if (static_cast<float>(u.score()) > best_sc) {
                best_sc = static_cast<float>(u.score());
                best_c = u.value();
              }
            }
            if (!best_c.empty()) {
              syl_tones[i].push_back(ToneOption{std::move(r), std::move(best_c), best_sc});
            }
          }
          std::sort(syl_tones[i].begin(), syl_tones[i].end(),
                    [](const ToneOption& a, const ToneOption& b) { return a.best_score > b.best_score; });
          if (syl_tones[i].empty()) {
            all_complete = false;
          }
        }

        std::unordered_set<std::string> seen_tl;
        std::vector<CandItem> exact_hits;

        auto queryPhraseCombo = [&](const std::string& reading_key, std::vector<CandItem>& dst) {
          auto unis = lm_->getUnigrams(reading_key);
          for (const auto& u : unis) {
            if (isRawBopomofoGlyph(u.value())) continue;
            dst.push_back(CandItem{u.value(), FK_CAND_ZHUYIN_FULL, static_cast<float>(u.score())});
          }
        };

        // 2a) Direct exact N-syllable toneless phrase lookup (2..4 syllables, bounded <= 27 LM queries)
        if (all_complete && n_syl >= 2 && n_syl <= 4) {
          if (n_syl == 2) {
            const size_t k0 = std::min<size_t>(syl_tones[0].size(), 5);
            const size_t k1 = std::min<size_t>(syl_tones[1].size(), 5);
            for (size_t i = 0; i < k0; ++i) {
              for (size_t j = 0; j < k1; ++j) {
                queryPhraseCombo(syl_tones[0][i].reading + "-" + syl_tones[1][j].reading, exact_hits);
              }
            }
          } else if (n_syl == 3) {
            const size_t k0 = std::min<size_t>(syl_tones[0].size(), 3);
            const size_t k1 = std::min<size_t>(syl_tones[1].size(), 3);
            const size_t k2 = std::min<size_t>(syl_tones[2].size(), 3);
            for (size_t i = 0; i < k0; ++i) {
              for (size_t j = 0; j < k1; ++j) {
                std::string p01 = syl_tones[0][i].reading + "-" + syl_tones[1][j].reading + "-";
                for (size_t k = 0; k < k2; ++k) {
                  queryPhraseCombo(p01 + syl_tones[2][k].reading, exact_hits);
                }
              }
            }
          } else if (n_syl == 4) {
            const size_t k0 = std::min<size_t>(syl_tones[0].size(), 2);
            const size_t k1 = std::min<size_t>(syl_tones[1].size(), 2);
            const size_t k2 = std::min<size_t>(syl_tones[2].size(), 2);
            const size_t k3 = std::min<size_t>(syl_tones[3].size(), 2);
            for (size_t i = 0; i < k0; ++i) {
              for (size_t j = 0; j < k1; ++j) {
                std::string p01 = syl_tones[0][i].reading + "-" + syl_tones[1][j].reading + "-";
                for (size_t k = 0; k < k2; ++k) {
                  std::string p012 = p01 + syl_tones[2][k].reading + "-";
                  for (size_t m = 0; m < k3; ++m) {
                    queryPhraseCombo(p012 + syl_tones[3][m].reading, exact_hits);
                  }
                }
              }
            }
          }
          std::sort(exact_hits.begin(), exact_hits.end(),
                    [](const CandItem& a, const CandItem& b) { return a.score > b.score; });
          for (const auto& c : exact_hits) {
            if (seen_tl.insert(c.text).second) {
              toneless_cands.push_back(c);
              has_exact_toneless_phrase = true;
              has_verified_multi_toneless = true;
            }
          }
        }

        // 2b) Span DP composition for N in [2..5] complete toneless syllables (e.g. ㄕㄥㄉㄢㄎㄨㄞㄌㄜ -> 聖誕快樂)
        if (all_complete && n_syl >= 2 && n_syl <= 5 && (exact_hits.empty() || n_syl >= 3)) {
          struct BestSpan {
            std::string text;
            float score = -1e9f;
            bool has_multichar = false;
          };
          std::vector<BestSpan> dp(n_syl + 1);
          dp[0].score = 0.0f;

          for (size_t i = 0; i < n_syl; ++i) {
            if (dp[i].score < -1e8f) continue;
            // Length 1
            if (!syl_tones[i].empty()) {
              float sc = dp[i].score + syl_tones[i][0].best_score;
              if (sc > dp[i + 1].score) {
                dp[i + 1].score = sc;
                dp[i + 1].text = dp[i].text + syl_tones[i][0].best_char;
                dp[i + 1].has_multichar = dp[i].has_multichar;
              }
            }
            // Length 2
            if (i + 2 <= n_syl) {
              std::string best_w;
              float best_w_sc = -1e9f;
              const size_t k0 = std::min<size_t>(syl_tones[i].size(), 4);
              const size_t k1 = std::min<size_t>(syl_tones[i + 1].size(), 4);
              for (size_t a = 0; a < k0; ++a) {
                for (size_t b = 0; b < k1; ++b) {
                  auto unis = lm_->getUnigrams(syl_tones[i][a].reading + "-" + syl_tones[i + 1][b].reading);
                  for (const auto& u : unis) {
                    if (isRawBopomofoGlyph(u.value())) continue;
                    if (static_cast<float>(u.score()) > best_w_sc) {
                      best_w_sc = static_cast<float>(u.score());
                      best_w = u.value();
                    }
                  }
                }
              }
              if (!best_w.empty()) {
                float sc = dp[i].score + best_w_sc + 0.8f;
                if (sc > dp[i + 2].score) {
                  dp[i + 2].score = sc;
                  dp[i + 2].text = dp[i].text + best_w;
                  dp[i + 2].has_multichar = true;
                }
              }
            }
            // Length 3
            if (i + 3 <= n_syl) {
              std::string best_w;
              float best_w_sc = -1e9f;
              const size_t k0 = std::min<size_t>(syl_tones[i].size(), 3);
              const size_t k1 = std::min<size_t>(syl_tones[i + 1].size(), 3);
              const size_t k2 = std::min<size_t>(syl_tones[i + 2].size(), 3);
              for (size_t a = 0; a < k0; ++a) {
                for (size_t b = 0; b < k1; ++b) {
                  std::string p01 = syl_tones[i][a].reading + "-" + syl_tones[i + 1][b].reading + "-";
                  for (size_t c = 0; c < k2; ++c) {
                    auto unis = lm_->getUnigrams(p01 + syl_tones[i + 2][c].reading);
                    for (const auto& u : unis) {
                      if (isRawBopomofoGlyph(u.value())) continue;
                      if (static_cast<float>(u.score()) > best_w_sc) {
                        best_w_sc = static_cast<float>(u.score());
                        best_w = u.value();
                      }
                    }
                  }
                }
              }
              if (!best_w.empty()) {
                float sc = dp[i].score + best_w_sc + 1.5f;
                if (sc > dp[i + 3].score) {
                  dp[i + 3].score = sc;
                  dp[i + 3].text = dp[i].text + best_w;
                  dp[i + 3].has_multichar = true;
                }
              }
            }
          }

          if (!dp[n_syl].text.empty() && dp[n_syl].has_multichar && seen_tl.insert(dp[n_syl].text).second) {
            toneless_cands.push_back(CandItem{dp[n_syl].text, FK_CAND_ZHUYIN_FULL, dp[n_syl].score});
            has_exact_toneless_phrase = true;
            has_verified_multi_toneless = true;
          }
        }

        // 2c) Syllable-verified shorthand supplement:
        // Filters initial-only shorthand candidates against the exact multi-symbol syllables typed
        // (e.g. for ㄕㄥㄉ -> promotes 生的/聖誕/生動/省電 while rejecting unrelated 受到/時代!).
        if (shorthand_.isLoaded() && syl_initials.size() == n_syl) {
          ShorthandEngine::Hit proj_hits[32];
          size_t pn = shorthand_.lookup(syl_initials.data(), syl_initials.size(), proj_hits, 32);

          size_t total_multi = 0;
          for (size_t i = 0; i < n_syl; ++i) {
            if (syls[i].size() > 3) ++total_multi;
          }

          std::vector<CandItem> full_verified;
          std::vector<CandItem> partial_verified;
          for (size_t i = 0; i < pn; ++i) {
            std::string phrase(proj_hits[i].phrase);
            // Split phrase into UTF-8 codepoints
            std::vector<std::string> chars;
            chars.reserve(n_syl);
            for (size_t p = 0; p < phrase.size();) {
              unsigned char b0 = static_cast<unsigned char>(phrase[p]);
              size_t clen = (b0 < 0x80u) ? 1u : ((b0 & 0xE0u) == 0xC0u) ? 2u : ((b0 & 0xF0u) == 0xE0u) ? 3u : 4u;
              if (p + clen > phrase.size()) clen = phrase.size() - p;
              chars.push_back(phrase.substr(p, clen));
              p += clen;
            }
            if (chars.size() != n_syl) continue;

            size_t matched_multi = 0;
            for (size_t sIdx = 0; sIdx < n_syl; ++sIdx) {
              if (syls[sIdx].size() > 3 && valid_chars[sIdx].count(chars[sIdx]) > 0) {
                ++matched_multi;
              }
            }
            if (matched_multi == total_multi) {
              full_verified.push_back(CandItem{std::move(phrase), FK_CAND_ZHUYIN_SHORTHAND, proj_hits[i].score});
            } else if (matched_multi > 0 && matched_multi + 1 >= total_multi) {
              partial_verified.push_back(CandItem{std::move(phrase), FK_CAND_ZHUYIN_SHORTHAND, proj_hits[i].score - 2.0f});
            }
          }

          for (const auto& c : full_verified) {
            if (seen_tl.insert(c.text).second) {
              toneless_cands.push_back(c);
              has_verified_multi_toneless = true;
            }
          }
          for (const auto& c : partial_verified) {
            if (seen_tl.insert(c.text).second) {
              toneless_cands.push_back(c);
            }
          }
          // Last-resort fallback only if ZERO exact/verified candidates matched
          if (toneless_cands.empty()) {
            for (size_t i = 0; i < pn && i < 8; ++i) {
              std::string phrase(proj_hits[i].phrase);
              if (seen_tl.insert(phrase).second) {
                toneless_cands.push_back(CandItem{std::move(phrase), FK_CAND_ZHUYIN_SHORTHAND, proj_hits[i].score - 4.0f});
              }
            }
          }
        }
      } else if (shorthand_.isLoaded() && !track_a_has_multichar_node &&
                 syl_initials.size() >= 2 && syl_initials.size() <= ShorthandEngine::kMaxSyllables) {
        ShorthandEngine::Hit proj_hits[12];
        size_t pn = shorthand_.lookup(syl_initials.data(), syl_initials.size(), proj_hits, 12);
        for (size_t i = 0; i < pn; ++i) {
          toneless_cands.push_back(
              CandItem{std::string(proj_hits[i].phrase), FK_CAND_ZHUYIN_SHORTHAND, proj_hits[i].score});
        }
      }
    }
  }

  // Track C: Bilingual mixed English (SymSpell) — skipped when pure-Zhuyin mode is enabled.
  // In strict-tone Zhuyin mode (no_toneless_shorthand_), when the user is mid-syllable on a real
  // Mandarin syllable (e.g. 'tj' -> ㄔㄨ, 'ji' -> ㄨㄛ), do NOT let fuzzy/raw English hijack composing.
  const bool strict_mid_zhuyin =
      no_toneless_shorthand_ && !track_a_broken_ && !reading_buf_.isEmpty() &&
      grid_->length() == 0 && hasAnyTonedMandarinUnigram(lm_, reading_buf_.syllable());
  SymSpellMmapEngine::Suggestion en_sugs[8];
  size_t en_count = 0;
  bool has_exact_en = false;
  if (!no_mixed_english_ && symspell_.isLoaded() && isAsciiAlphaString(raw_ascii_) &&
      raw_ascii_.size() >= 2) {
    en_count = symspell_.lookup(raw_ascii_, en_sugs, 8);
    if (en_count > 0 && en_sugs[0].distance == 0) {
      has_exact_en = true;
    }
  }

  // Detect weak toneless 1-char Tone-1 fragmentation (e.g. "helo" -> "疵高ㄟ", "ok" -> "ㄟ婀")
  bool track_a_is_weak_toneless_fragment =
      track_a_has_full_valid && !any_tone_typed_ && !track_a_has_multichar_node &&
      raw_ascii_.size() >= 2 &&
      (track_a_total_score / static_cast<double>(std::max<size_t>(1, grid_->length() + 1)) < -3.5);

  bool track_a_strong = track_a_has_full_valid && !track_a_is_weak_toneless_fragment;
  bool sh_has_direct = !sh_cands.empty() && sh_cands[0].score > -6.0f;

  bool high_freq_en_exact =
      has_exact_en &&
      ((raw_ascii_.size() >= 4 && en_sugs[0].word_id < 25000) ||
       (raw_ascii_.size() == 3 && en_sugs[0].word_id < 12000) ||
       (raw_ascii_.size() == 2 && en_sugs[0].word_id < 1500));

  if (strict_mid_zhuyin) {
    if (!high_freq_en_exact) {
      en_count = 0;
      has_exact_en = false;
    } else if (en_count > 1) {
      en_count = 1;
    }
  }

  // Arbitration:
  // 1. Strong English: no tones typed, Track A is NOT strong, and SymSpell found exact or 1-edit
  //    English word (for 3+ letter words or ultra-common 2-letter words like "ok"/"go"/"hi")
  //    without a stronger direct shorthand phrase. Additionally, when a strong verified
  //    multi-syllable (2-5 syllables) toneless Chinese phrase exists (strong_toneless_b2),
  //    English only leads if it is a high-frequency exact dictionary word (high_freq_en_exact,
  //    e.g. "job"/"joe"/"ups"); lower-frequency exact/fuzzy words (e.g. "cob"/"sob") yield.
  bool english_leads =
      (en_count > 0) && !any_tone_typed_ && !track_a_strong &&
      ((high_freq_en_exact && (raw_ascii_.size() >= 4 || !sh_has_direct)) ||
       (raw_ascii_.size() >= 4 && !sh_has_direct) ||
       (raw_ascii_.size() >= 3 && sh_cands.empty()));

  bool is_single_toneless_syl =
      !toneless_cands.empty() && grid_->length() == 0 && !reading_buf_.isEmpty() && !has_verified_multi_toneless;
  bool multi_toneless_beats_sh =
      !toneless_cands.empty() &&
      (has_exact_toneless_phrase ||
       (has_verified_multi_toneless && (sh_cands.empty() || toneless_cands[0].score > sh_cands[0].score + 1.0f)) ||
       (grid_->length() >= 1 && (sh_cands.empty() || toneless_cands[0].score > sh_cands[0].score + 1.0f)));

  bool shorthand_leads =
      !english_leads && !sh_cands.empty() && !multi_toneless_beats_sh &&
      (!track_a_strong || !any_tone_typed_);

  std::vector<CandItem> half_toned_cands;
  evaluateHalfTonedRescue(track_a_unigram_score, track_a_has_multichar_node,
                          track_a_sentence, &half_toned_cands);
  const bool strong_half_toned =
      !half_toned_cands.empty() && half_toned_cands[0].score > -6.0f;

  const bool strong_toneless_sh =
      !any_tone_typed_ && !sh_cands.empty() && sh_cands[0].score > -6.0f;
  const bool strong_toneless_b2 =
      !any_tone_typed_ && has_verified_multi_toneless && !toneless_cands.empty() &&
      toneless_cands[0].score > -6.0f;
  const bool track_r_would_beat_a =
      track_r.valid && !strong_toneless_sh &&
      (!track_a_has_full_valid ||
       (track_r.syllable_count < track_a_syl_count && !track_a_tail_is_multichar &&
        track_r.total_score > track_a_total_score - 0.5));
  const bool track_r_beats_a =
      track_r_would_beat_a &&
      !track_r.has_medial_vowel_then_consonant &&
      !((strong_toneless_b2 || strong_half_toned) && track_r.has_consonant_reversal);

  // Part 3: Three-tier Context-Aware First-Symbol Association (prev2/prev1 + first Bopomofo sym)
  std::vector<CandItem> ctx_cands;
  if (!no_first_symbol_assoc_ && !no_toneless_shorthand_ && !english_mode_active_ &&
      !pinyin_mode_active_ && !any_tone_typed_ && !armor_mode_ && !segment_cursor_active_ &&
      raw_ascii_.size() == 1 && grid_->length() == 0 && !reading_buf_.isEmpty() &&
      !reading_buf_.hasToneMarker() &&
      (!preceding_prev2_.empty() || !preceding_prev1_.empty())) {
    std::string first_sym = reading_buf_.composedString();
    if (first_sym.size() >= 3 && isRawBopomofoGlyph(first_sym.substr(0, 3))) {
      first_sym = first_sym.substr(0, 3);
      std::unordered_set<std::string> seen_ctx;
      auto pushCtx = [&](const std::string& phrase, float score) {
        if (phrase.empty() || ctx_cands.size() >= 5u) return;
        if (seen_ctx.insert(phrase).second) {
          ctx_cands.push_back(CandItem{phrase, FK_CAND_CONTEXT_ASSOC, score});
        }
      };

      // Tier 1: Personal SQLCipher habit transitions (ctx2 highest priority, then ctx1)
      if (user_db_ && !user_db_->isLearningFrozen()) {
        if (!preceding_prev2_.empty()) {
          auto hits2 = user_db_->queryByNsKey("ctx2", preceding_prev2_ + "\x1f" + first_sym, 5u);
          for (size_t i = 0; i < hits2.size(); ++i) {
            pushCtx(hits2[i].first, 20.0f - static_cast<float>(i) * 0.1f);
          }
        }
        if (!preceding_prev1_.empty() && ctx_cands.size() < 5u) {
          auto hits1 = user_db_->queryByNsKey("ctx1", preceding_prev1_ + "\x1f" + first_sym, 5u);
          for (size_t i = 0; i < hits1.size(); ++i) {
            pushCtx(hits1[i].first, 15.0f - static_cast<float>(i) * 0.1f);
          }
        }
      }

      // Tier 2: Static mmap AssociatedPhrasesV2 prefix + next-syllable first-symbol filter
      if (ctx_cands.size() < 5u && base_lm_ && base_lm_->isAssociatedPhrasesV2Loaded()) {
        auto toTradIfNeeded = [&](const std::string& s) -> std::string {
          if (s.empty()) return s;
          if (opencc_.mode() == FK_OPENCC_TW_TO_S || opencc_.mode() == FK_OPENCC_TW_TO_SP) {
            std::string conv;
            if (opencc_.convertWithModeChecked(FK_OPENCC_S_TO_TW, s, &conv) && !conv.empty()) {
              return conv;
            }
          }
          return s;
        };
        std::string prev2_q = toTradIfNeeded(preceding_prev2_);
        std::string prev1_q = toTradIfNeeded(preceding_prev1_);

        if (!prev2_q.empty()) {
          unsigned char b0 = static_cast<unsigned char>(prev2_q[0]);
          size_t c1_len = (b0 < 0x80u) ? 1u : ((b0 & 0xE0u) == 0xC0u) ? 2u : ((b0 & 0xF0u) == 0xE0u) ? 3u : 4u;
          if (c1_len > prev2_q.size()) c1_len = prev2_q.size();
          std::string c1_key = prev2_q.substr(0, c1_len) + "-";
          std::vector<std::string> suffixes2;
          lookupAssocSuffixesFast(c1_key, prev2_q, first_sym, 2u, 5u, &suffixes2);
          for (const auto& sfx : suffixes2) {
            pushCtx(sfx, 10.0f);
            if (ctx_cands.size() >= 5u) break;
          }
        }
        if (ctx_cands.size() < 4u && !prev1_q.empty()) {
          std::string c1_key = prev1_q + "-";
          std::vector<std::string> suffixes1;
          lookupAssocSuffixesFast(c1_key, prev1_q, first_sym, 1u, 5u, &suffixes1);
          for (const auto& sfx : suffixes1) {
            pushCtx(sfx, 6.0f);
            if (ctx_cands.size() >= 5u) break;
          }
        }
      }
    }
  }

  const bool ctx_assoc_active = !ctx_cands.empty();
  if (!ctx_assoc_active && strong_toneless_b2 && track_r_would_beat_a && !track_r_beats_a) {
    strong_toneless_suppressed_track_r_ = true;
  }

  // Track whether any walked Track A segment is asserted by an overlay PROTECT_TOP1 so neither
  // contextual chain promotion nor post-walk user_db_ boosts can overturn a protected segment.
  bool track_a_has_protected_segment = false;
  if (track_a_has_full_valid && composite_lm_ && grid_ && !track_a_segments.empty()) {
    const auto& g_readings = grid_->readings();
    for (const auto& seg : track_a_segments) {
      if (seg.len == 0u || seg.start + seg.len > g_readings.size()) continue;
      std::string seg_reading;
      for (size_t k = 0u; k < seg.len; ++k) {
        if (k > 0u) seg_reading.push_back('-');
        seg_reading += g_readings[seg.start + k];
      }
      if (composite_lm_->isOverlayProtected(seg_reading, seg.value)) {
        track_a_has_protected_segment = true;
        break;
      }
    }
  }

  if (ctx_assoc_active) {
    for (const auto& c : ctx_cands) {
      pushCand(c.text, c.source, c.score);
    }
    for (size_t i = 0; i < toneless_cands.size() && i < 16; ++i) {
      pushCand(toneless_cands[i].text, toneless_cands[i].source, toneless_cands[i].score);
    }
  } else if (track_r_beats_a) {
    track_r_won_top1_ = true;
    track_r_reading_display_ = track_r.reading_display;
    pushCand(track_r.top_sentence, FK_CAND_ZHUYIN_FULL, static_cast<float>(track_r.total_score));
    for (size_t i = 0; i < track_r.alt_candidates.size() && i < 8; ++i) {
      pushCand(track_r.alt_candidates[i], FK_CAND_ZHUYIN_FULL,
               static_cast<float>(track_r.total_score) - 0.1f * static_cast<float>(i + 1));
    }
    if (track_a_has_full_valid) {
      pushCand(track_a_sentence, FK_CAND_ZHUYIN_FULL, static_cast<float>(track_a_total_score));
    }
    for (const auto& full_val : full_tail_cands) {
      pushCand(full_val, FK_CAND_ZHUYIN_FULL, -1.0f);
      if (current_candidates_.size() >= 24) break;
    }
    for (size_t i = 0; i < toneless_cands.size() && i < 8; ++i) {
      pushCand(toneless_cands[i].text, toneless_cands[i].source, toneless_cands[i].score);
    }
    for (size_t i = 0; i < sh_cands.size() && i < 4; ++i) {
      pushCand(sh_cands[i].text, FK_CAND_ZHUYIN_SHORTHAND, sh_cands[i].score);
    }
  } else if (english_leads && !has_exact_toneless_phrase &&
             !(strong_toneless_b2 && !high_freq_en_exact)) {
    for (size_t i = 0; i < en_count && i < 6; ++i) {
      std::string w = applyShiftCase(std::string(en_sugs[i].word), raw_ascii_);
      uint32_t src = (en_sugs[i].distance == 0) ? FK_CAND_ENGLISH_EXACT : FK_CAND_ENGLISH_FUZZY;
      pushCand(w, src, 8.0f - static_cast<float>(i));
    }
    for (size_t i = 0; i < toneless_cands.size() && i < 12; ++i) {
      pushCand(toneless_cands[i].text, toneless_cands[i].source, toneless_cands[i].score);
    }
    for (size_t i = 0; i < sh_cands.size() && i < 6; ++i) {
      pushCand(sh_cands[i].text, FK_CAND_ZHUYIN_SHORTHAND, sh_cands[i].score);
    }
    if (track_a_has_full_valid) {
      pushCand(track_a_sentence, FK_CAND_ZHUYIN_FULL, static_cast<float>(track_a_total_score));
    }
  } else if (is_single_toneless_syl) {
    // Single valid toneless syllable (e.g. ㄨㄛ -> 我, ㄋㄧ -> 你, ㄉㄜ -> 的, ㄕㄣ -> 什/身/神):
    // surface top toneless character #1 immediately, while keeping high-freq 2-key shorthand in Top-3!
    pushCand(toneless_cands[0].text, toneless_cands[0].source, toneless_cands[0].score);
    if (!sh_cands.empty() && sh_cands[0].score > -5.5f) {
      pushCand(sh_cands[0].text, FK_CAND_ZHUYIN_SHORTHAND, sh_cands[0].score);
    }
    if (sh_cands.size() >= 2 && sh_cands[1].score > -5.5f) {
      pushCand(sh_cands[1].text, FK_CAND_ZHUYIN_SHORTHAND, sh_cands[1].score);
    }
    for (size_t i = 1; i < toneless_cands.size() && i < 16; ++i) {
      pushCand(toneless_cands[i].text, toneless_cands[i].source, toneless_cands[i].score);
    }
    for (size_t i = 0; i < sh_cands.size() && i < 6; ++i) {
      pushCand(sh_cands[i].text, FK_CAND_ZHUYIN_SHORTHAND, sh_cands[i].score);
    }
    if (en_count > 0 && high_freq_en_exact) {
      uint32_t src = (en_sugs[0].distance == 0) ? FK_CAND_ENGLISH_EXACT : FK_CAND_ENGLISH_FUZZY;
      pushCand(applyShiftCase(std::string(en_sugs[0].word), raw_ascii_), src, 4.0f);
    }
  } else if (shorthand_leads) {
    pushCand(sh_cands[0].text, FK_CAND_ZHUYIN_SHORTHAND, sh_cands[0].score);
    // Surface exact high-frequency or 4+-letter English collision in slot 2
    if (en_count > 0 && (high_freq_en_exact || raw_ascii_.size() >= 4)) {
      uint32_t src = (en_sugs[0].distance == 0) ? FK_CAND_ENGLISH_EXACT : FK_CAND_ENGLISH_FUZZY;
      pushCand(applyShiftCase(std::string(en_sugs[0].word), raw_ascii_), src, 6.0f);
    }
    for (size_t i = 1; i < sh_cands.size() && i < 12; ++i) {
      pushCand(sh_cands[i].text, FK_CAND_ZHUYIN_SHORTHAND, sh_cands[i].score);
    }
    if (track_a_has_full_valid) {
      pushCand(track_a_sentence, FK_CAND_ZHUYIN_FULL, static_cast<float>(track_a_total_score));
    }
    for (size_t i = 0; i < en_count && i < 3; ++i) {
      uint32_t src = (en_sugs[i].distance == 0) ? FK_CAND_ENGLISH_EXACT : FK_CAND_ENGLISH_FUZZY;
      pushCand(applyShiftCase(std::string(en_sugs[i].word), raw_ascii_), src, 4.0f);
    }
  } else if (track_a_has_full_valid) {
    // Learned contextual bigram chain (zh_syl + zh_ctx):
    // When the user previously committed characters sequentially (e.g. 蔡 -> 峰 -> 維) and now
    // types all syllables continuously (ㄘㄞˋㄈㄥㄨㄟˊ), reconstruct the verified contiguous chain
    // across broken ReadingGrid boundaries (even if a low-freq 2-char phrase like 封為 exists)
    // WITHOUT ever overriding a single complete dictionary word (e.g. 蔬菜/颱風/以為/封為 alone)
    // or mutating unrelated single-char positions (e.g. 菜很好吃 stays 菜很好吃).
    // Works both when reading_buf_ is empty and while typing an uncommitted trailing syllable
    // (when !track_a_pushed_temp, preventing mid-syllable preview flicker).
    std::string ctx_chain_sentence;
    bool ctx_chain_promote_top1 = false;
    bool has_ctx_chain = false;
    if (!armor_mode_ && !track_a_has_protected_segment && !english_mode_active_ &&
        !pinyin_mode_active_ && !ctx_assoc_active && !segment_cursor_active_ &&
        segment_overrides_.empty() && !track_a_broken_ && !track_a_pushed_temp && grid_ &&
        grid_->length() >= 2u && grid_->length() <= 16u &&
        !track_a_segments.empty() &&
        buildContextualChainCandidate(grid_->readings(), track_a_segments,
                                      &ctx_chain_sentence, &ctx_chain_promote_top1)) {
      has_ctx_chain = true;
    }

    // Level 2 (Balanced) / Level 3 (Aggressive) contextual neighbor repair:
    // If a physical adjacent key swap on the completed syllable yields a significantly stronger
    // multi-char phrase in ReadingGrid, promote it to Candidate #1 while ALWAYS preserving the
    // literal sentence right behind it as Candidate #2 so users can tap back in 1 touch.
    // Skip neighbor swap when exact keystrokes already match a high-confidence half-toned phrase
    // (e.g. ㄨㄛㄕˋ -> 我是, ㄋㄧㄏㄠˇ -> 你好), a protected overlay segment, or a verified contextual chain.
    std::string ctx_repaired_sentence;
    double ctx_repaired_score = -1e9;
    bool has_ctx_repair = false;
    if (half_toned_cands.empty() && !track_a_has_protected_segment &&
        !(has_ctx_chain && ctx_chain_promote_top1) &&
        zhuyin_layout_ == FK_ZHUYIN_STANDARD &&
        neighbor_repair_level_ >= FK_ZHUYIN_REPAIR_BALANCED &&
        !track_a_broken_ && !segment_cursor_active_ && segment_overrides_.empty() &&
        reading_buf_.isEmpty() && grid_ && grid_->length() >= 2u &&
        evaluateContextualNeighborRepair(track_a_unigram_score, track_a_sentence,
                                         &ctx_repaired_sentence, &ctx_repaired_score)) {
      has_ctx_repair = true;
      neighbor_repaired_ = true;
    }

    // When user hasn't typed any tone yet (e.g. ㄕㄥㄉㄢ -> 聖誕, ㄨㄛ -> 我, ㄋㄧㄏㄠ -> 你好),
    // promote exact/verified toneless matches ahead of Tone-1-only fragmentation (e.g. 生丹)!
    if (!toneless_cands.empty() && (has_verified_multi_toneless || !track_a_has_multichar_node)) {
      for (size_t i = 0; i < toneless_cands.size() && i < 16; ++i) {
        pushCand(toneless_cands[i].text, toneless_cands[i].source, toneless_cands[i].score);
      }
    }
    for (size_t i = 0; i < half_toned_cands.size() && i < 8; ++i) {
      pushCand(half_toned_cands[i].text, half_toned_cands[i].source, half_toned_cands[i].score);
    }
    if (has_ctx_chain && ctx_chain_promote_top1) {
      pushCand(ctx_chain_sentence, FK_CAND_ZHUYIN_FULL,
               static_cast<float>(track_a_total_score) + 0.5f);
    }
    if (has_ctx_repair) {
      pushCand(ctx_repaired_sentence, FK_CAND_ZHUYIN_FULL, static_cast<float>(ctx_repaired_score));
    }
    pushCand(track_a_sentence, FK_CAND_ZHUYIN_FULL, static_cast<float>(track_a_total_score));
    if (has_ctx_chain && !ctx_chain_promote_top1) {
      pushCand(ctx_chain_sentence, FK_CAND_ZHUYIN_FULL,
               static_cast<float>(track_a_total_score) - 0.1f);
    }
    if (en_count > 0 && !any_tone_typed_ && (has_exact_en || raw_ascii_.size() >= 4)) {
      uint32_t src = (en_sugs[0].distance == 0) ? FK_CAND_ENGLISH_EXACT : FK_CAND_ENGLISH_FUZZY;
      pushCand(applyShiftCase(std::string(en_sugs[0].word), raw_ascii_), src, 5.0f);
    }
    for (size_t i = 0; i < sh_cands.size() && i < 4; ++i) {
      pushCand(sh_cands[i].text, FK_CAND_ZHUYIN_SHORTHAND, sh_cands[i].score);
    }
    for (const auto& full_val : full_tail_cands) {
      pushCand(full_val, FK_CAND_ZHUYIN_FULL, -1.0f);
      if (current_candidates_.size() >= 24) break;
    }
  } else {
    for (size_t i = 0; i < half_toned_cands.size() && i < 8; ++i) {
      pushCand(half_toned_cands[i].text, half_toned_cands[i].source, half_toned_cands[i].score);
    }
    for (size_t i = 0; i < toneless_cands.size() && i < 16; ++i) {
      pushCand(toneless_cands[i].text, toneless_cands[i].source, toneless_cands[i].score);
    }
    for (size_t i = 0; i < en_count && i < 6; ++i) {
      std::string w = applyShiftCase(std::string(en_sugs[i].word), raw_ascii_);
      uint32_t src = (en_sugs[i].distance == 0) ? FK_CAND_ENGLISH_EXACT : FK_CAND_ENGLISH_FUZZY;
      pushCand(w, src, 5.0f - static_cast<float>(i));
    }
  }

  // Personal frequency learning boost (frozen in Armor Mode):
  // Promote user-selected items cleanly to the front WITHOUT comparing heterogeneous raw scores
  // across Track A (-15.0), tail (-1.0), and English (+6.0) — preserves exact arbitration order for unboosted items!
  // Also preserve explicit Track R secondary fallback at slot 1 when Track A won, shorthand is empty,
  // or a strong multi-syllable toneless phrase (2-5 syllables) beat shorthand; when initial-code
  // shorthand leads, append after Top-3 shorthand cards instead.
  if (!ctx_assoc_active && !track_r_beats_a && track_r.valid && !track_r.top_sentence.empty()) {
    const bool tighter_than_a =
        !track_a_has_full_valid || track_r.syllable_count < track_a_syl_count;
    if (any_tone_typed_ || sh_cands.empty() || (strong_toneless_b2 && multi_toneless_beats_sh)) {
      if (tighter_than_a) {
        if (current_candidates_.empty() && invalid_syllable_alert_) {
          std::string raw_fb = rawToBopomofoFallback(raw_ascii_);
          if (raw_fb.empty()) raw_fb = raw_ascii_;
          pushCand(raw_fb, FK_CAND_RAW_FALLBACK, -50.0f);
        }
        CandItem r_fallback{track_r.top_sentence, FK_CAND_ZHUYIN_FULL,
                            static_cast<float>(track_r.total_score)};
        if (seen.insert(r_fallback.text).second && current_candidates_.size() < FK_MAX_CANDIDATES) {
          size_t ins_pos = current_candidates_.empty() ? 0u : 1u;
          current_candidates_.insert(current_candidates_.begin() + static_cast<ptrdiff_t>(ins_pos),
                                     std::move(r_fallback));
        }
      }
    } else if (tighter_than_a) {
      // Toneless shorthand is active: never displace Top-3 shorthand cards at slot 1; append after them.
      pushCand(track_r.top_sentence, FK_CAND_ZHUYIN_FULL, static_cast<float>(track_r.total_score));
    }
  }
  // Phase 2A / Issue #17: Declarative TopicPack & DictPatch overlays (0 KB dirty mmap, filtered by style_profile_).
  // Sub-spans (1..kMaximumSpanLength = 8 syllables) are now applied directly inside CompositeLanguageModel
  // so TopicPack/DictPatch phrases participate natively in ReadingGrid & Bigram Lattice Viterbi segmentation
  // without double-scoring! Here we:
  //   1. Apply full-sentence applyOverlayDict() ONLY when the active reading exceeds ReadingGrid's max span (> 8).
  //   2. Always check PROTECT_TOP1 status so L9 NumericClassifier & user_db_ boosts never demote a protected Top-1.
  bool top1_overlay_protected = false;
  if (!active_reading_key_.empty() && !english_mode_active_ && !pinyin_mode_active_ &&
      !ctx_assoc_active && segment_overrides_.empty()) {
    const size_t active_syl_len =
        1u + static_cast<size_t>(std::count(active_reading_key_.begin(), active_reading_key_.end(), '-'));
    if (active_syl_len > Formosa::Gramambular2::ReadingGrid::kMaximumSpanLength) {
      std::vector<std::string> protected_texts;
      for (auto rit = mounted_packs_.rbegin(); rit != mounted_packs_.rend(); ++rit) {
        if (rit->dict && rit->dict->isLoaded()) {
          float w = static_cast<float>(rit->weight_x100) / 100.0f;
          if (w <= 0.0f) w = 1.0f;
          applyOverlayDict(*rit->dict, active_reading_key_, w, false, &protected_texts);
        }
      }
      if (dictpatch_.isLoaded()) {
        applyOverlayDict(dictpatch_, active_reading_key_, 1.0f, true, &protected_texts);
      }
      if (!protected_texts.empty() && !current_candidates_.empty()) {
        const std::string& top_text = current_candidates_[0].text;
        top1_overlay_protected =
            std::find(protected_texts.begin(), protected_texts.end(), top_text) != protected_texts.end();
      }
    } else if (composite_lm_ && !current_candidates_.empty()) {
      top1_overlay_protected =
          composite_lm_->isOverlayProtected(active_reading_key_, current_candidates_[0].text) ||
          (track_a_has_protected_segment && current_candidates_[0].text == track_a_sentence);
    }
    if (!top1_overlay_protected && track_a_has_protected_segment && !current_candidates_.empty() &&
        current_candidates_[0].text == track_a_sentence) {
      top1_overlay_protected = true;
    }
  }

  // Phase 2A: Context-aware numeric + classifier boost (bounded context lookup, frozen in Armor Mode,
  // never overrides a protected DictPatch/TopicPack Top-1).
  if (!armor_mode_ && !top1_overlay_protected && !english_mode_active_ && !pinyin_mode_active_ &&
      !ctx_assoc_active && segment_overrides_.empty() && !preceding_tail_.empty() &&
      grid_ && grid_->length() <= 1 && reading_buf_.isEmpty() && !active_reading_key_.empty()) {
    applyNumericClassifierBoost(active_reading_key_);
  }

  if (!ctx_assoc_active && segment_overrides_.empty() && user_db_ &&
      !user_db_->isLearningFrozen() && current_candidates_.size() > 1) {
    const bool use_single_syl_boost =
        !english_mode_active_ && !pinyin_mode_active_ && grid_ && grid_->length() == 1u &&
        reading_buf_.isEmpty() && !active_reading_key_.empty() &&
        active_reading_key_.find('-') == std::string::npos;
    struct RankedCand {
      CandItem item;
      uint32_t boost;
      size_t orig_idx;
    };
    bool any_boost = false;
    std::vector<RankedCand> ranked;
    ranked.reserve(current_candidates_.size());
    for (size_t i = 0; i < current_candidates_.size(); ++i) {
      uint32_t cnt = user_db_->querySelectionBoost("zh", raw_ascii_, current_candidates_[i].text);
      if (use_single_syl_boost) {
        uint32_t syl_cnt = user_db_->querySelectionBoost(
            IUserDb::kNsZhSyl, active_reading_key_, current_candidates_[i].text);
        if (syl_cnt > cnt) cnt = syl_cnt;
      }
      if (cnt > 0) any_boost = true;
      ranked.push_back(RankedCand{std::move(current_candidates_[i]), cnt, i});
    }
    if (any_boost) {
      auto sort_begin = top1_overlay_protected ? (ranked.begin() + 1) : ranked.begin();
      std::stable_sort(sort_begin, ranked.end(),
                       [](const RankedCand& a, const RankedCand& b) {
                         if (a.boost != b.boost) return a.boost > b.boost;
                         return a.orig_idx < b.orig_idx;
                       });
    }
    current_candidates_.clear();
    for (auto& r : ranked) {
      current_candidates_.push_back(std::move(r.item));
    }
  }

  // Pure Zhuyin mode: offer literal Bopomofo symbols (ㄅㄆㄇ...) so users can type Bopomofo directly!
  // Mixed CN/EN mode: offer raw ASCII escape hatch at the end if alphabetical.
  if (no_mixed_english_) {
    std::string bpmf = rawToBopomofoFallback(raw_ascii_);
    if (!bpmf.empty()) {
      pushCand(bpmf, FK_CAND_RAW_FALLBACK, -50.0f);
    }
  } else if (!strict_mid_zhuyin && isAsciiAlphaString(raw_ascii_) && raw_ascii_.size() >= 2) {
    pushCand(raw_ascii_, FK_CAND_RAW_FALLBACK, -50.0f);
  }

  // Hard invariant: never return zero candidates while raw composing buffer is non-empty,
  // except strict-tone mid-syllable Zhuyin (which intentionally hides raw chips until a tone key).
  if (current_candidates_.empty() && !strict_mid_zhuyin) {
    std::string fallback = rawToBopomofoFallback(raw_ascii_);
    if (fallback.empty()) fallback = raw_ascii_;
    pushCand(fallback, FK_CAND_RAW_FALLBACK, -50.0f);
  }

  // In OpenCC Simplified/Variant output mode, deduplicate candidates that collapse to the same
  // display text (e.g. built-in 軟體->软件 alongside an imported Simplified 软件) while keeping
  // current_candidates_ indices strictly 1-to-1 with populateResponse().
  if (opencc_.mode() != FK_OPENCC_OFF && current_candidates_.size() > 1u && !segment_cursor_active_) {
    std::unordered_set<std::string> seen_disp;
    seen_disp.reserve(current_candidates_.size());
    std::vector<CandItem> deduped;
    deduped.reserve(current_candidates_.size());
    for (auto& c : current_candidates_) {
      std::string disp = maybeConvertOutput(c.text);
      if (seen_disp.insert(disp).second) {
        deduped.push_back(std::move(c));
      }
    }
    current_candidates_ = std::move(deduped);
  }
}

uint32_t KeyboardWanderEngine::utf8ToUtf16Len(const std::string& s) {
  uint32_t count = 0;
  for (size_t i = 0; i < s.size();) {
    unsigned char c = static_cast<unsigned char>(s[i]);
    if (c < 0x80) {
      ++count;
      i += 1;
    } else if ((c & 0xE0) == 0xC0) {
      ++count;
      i += 2;
    } else if ((c & 0xF0) == 0xE0) {
      ++count;
      i += 3;
    } else {
      count += 2;  // Surrogate pair for >= U+10000
      i += 4;
    }
  }
  return count;
}

void KeyboardWanderEngine::populateResponse(fk_response_t* out_resp, const std::string& committed,
                                     uint32_t consumed) {
  arena_.reset();
  std::memset(out_resp, 0, sizeof(*out_resp));

  std::string conv_committed = maybeConvertOutput(committed);
  out_resp->committed_text = arena_.copyString(conv_committed, &out_resp->committed_len);

  // Build composing preview string: top candidate if available, else current Bopomofo/Pinyin/raw
  std::string composing;
  if (!raw_ascii_.empty()) {
    if (english_mode_active_) {
      // Never mutate user's literal typed English letters inside composing preview (e.g. keep 'fo', not 'of')
      composing = raw_ascii_;
    } else if (pinyin_mode_active_) {
      if (!pinyin_segmented_preview_.empty()) {
        composing = pinyin_segmented_preview_;
      } else {
        composing = raw_ascii_;
      }
    } else if (no_toneless_shorthand_ && !track_a_broken_ && !reading_buf_.isEmpty() &&
               grid_->length() == 0 && hasAnyTonedMandarinUnigram(lm_, reading_buf_.syllable())) {
      composing = reading_buf_.composedString();
    } else if (!current_candidates_.empty()) {
      composing = maybeConvertOutput(current_candidates_[0].text);
      // Append unfinished Bopomofo reading if Track A is mid-syllable and didn't include it
      if (!track_a_broken_ && !reading_buf_.isEmpty() && !shorthand_eligible_ &&
          current_candidates_[0].source != FK_CAND_RAW_FALLBACK) {
        std::string cur = reading_buf_.composedString();
        if (no_toneless_shorthand_ || !hasRealMandarinUnigram(lm_, reading_buf_.syllable(), cur)) {
          composing += cur;
        }
      }
    } else if (!track_a_broken_ && !reading_buf_.isEmpty()) {
      composing = reading_buf_.composedString();
    } else if (no_mixed_english_) {
      composing = rawToBopomofoFallback(raw_ascii_);
    } else {
      composing = raw_ascii_;
    }
  }

  // Build live raw Bopomofo reading string (e.g. "ㄕㄥㄉㄢ") for SwiftKey-style floating indicator
  std::string reading_display;
  std::string segmented_reading;
  if (!raw_ascii_.empty() && !english_mode_active_ && !pinyin_mode_active_) {
    if (track_r_won_top1_ && !track_r_reading_display_.empty()) {
      reading_display = track_r_reading_display_;
      segmented_reading = track_r_reading_display_;
    } else if (zhuyin_layout_ == FK_ZHUYIN_STANDARD) {
      reading_display = daqianAsciiToBopomofo(raw_ascii_);
    } else {
      if (!track_a_broken_ && grid_ && grid_->length() > 0) {
        auto walk = grid_->walk();
        for (const auto& node : walk.nodes) {
          std::string r = node->reading();
          for (char c : r) {
            if (c != '-') reading_display.push_back(c);
          }
        }
      }
      if (!reading_buf_.isEmpty()) {
        reading_display += reading_buf_.composedString();
      }
      if (reading_display.empty()) {
        reading_display = raw_ascii_;
      }
    }

    if (!track_r_won_top1_ && !track_a_broken_ && grid_ && grid_->length() > 0) {
      const auto& rs = grid_->readings();
      for (size_t i = 0; i < rs.size(); ++i) {
        if (!segmented_reading.empty()) segmented_reading.push_back('|');
        segmented_reading += rs[i];
      }
      if (!reading_buf_.isEmpty()) {
        if (!segmented_reading.empty()) segmented_reading.push_back('|');
        segmented_reading += reading_buf_.composedString();
      }
    }
  }

  out_resp->composing_text = arena_.copyString(composing, &out_resp->composing_len);
  out_resp->reading_text = arena_.copyString(reading_display, &out_resp->reading_len);
  out_resp->cursor_utf16 = utf8ToUtf16Len(composing);
  out_resp->consumed = consumed;
  out_resp->armor_active = (user_db_ && user_db_->isLearningFrozen()) ? 1u : 0u;
  out_resp->syllable_count =
      (!track_a_broken_ && grid_) ? static_cast<uint16_t>(grid_->length()) : 0u;
  out_resp->active_syllable_cursor =
      (!track_a_broken_ && grid_)
          ? static_cast<uint16_t>(segment_cursor_active_ ? edit_cursor_ : grid_->length())
          : 0u;
  out_resp->active_segment_utf16_start = segment_cursor_active_ ? active_seg_utf16_start_ : 0u;
  out_resp->active_segment_utf16_end = segment_cursor_active_ ? active_seg_utf16_end_ : 0u;
  out_resp->segmented_reading_text =
      arena_.copyString(segmented_reading, &out_resp->segmented_reading_len);
  out_resp->segment_edit_active = segment_cursor_active_ ? 1u : 0u;
  out_resp->invalid_syllable_alert = invalid_syllable_alert_ ? 1u : 0u;
  out_resp->neighbor_repaired = neighbor_repaired_ ? 1u : 0u;

  uint32_t n = static_cast<uint32_t>(
      std::min<size_t>(current_candidates_.size(), FK_MAX_CANDIDATES));
  out_resp->candidate_count = n;
  for (uint32_t i = 0; i < n; ++i) {
    std::string disp = maybeConvertOutput(current_candidates_[i].text);
    out_resp->candidates[i].text = arena_.copyString(disp, &out_resp->candidates[i].text_len);
    out_resp->candidates[i].source = current_candidates_[i].source;
    out_resp->candidates[i].score = current_candidates_[i].score;
    out_resp->candidates[i].span_start = current_candidates_[i].span_start;
    out_resp->candidates[i].span_end = current_candidates_[i].span_end;
    out_resp->candidates[i].is_full_sentence = current_candidates_[i].is_full_sentence;
  }
}

void KeyboardWanderEngine::recordLatencyUs(uint64_t us) {
  latency_ring_[latency_cursor_] = us;
  latency_cursor_ = (latency_cursor_ + 1) % kLatencyWindow;
  if (latency_count_ < kLatencyWindow) ++latency_count_;
}

fk_status_t KeyboardWanderEngine::processKey(const fk_key_event_t& ev, fk_response_t* out_resp) {
  if (!out_resp || ev.struct_size != sizeof(fk_key_event_t)) {
    ++error_count_;
    return FK_ERR_INVALID_ARG;
  }
  if (!lm_ || !grid_) {
    ++error_count_;
    return FK_ERR_NOT_READY;
  }

  auto t0 = SteadyClock::now();
  ++total_keystrokes_;
  invalid_syllable_alert_ = false;
  neighbor_repaired_ = false;

  std::string committed;
  uint32_t consumed = 1u;

  switch (ev.event_type) {
    case FK_KEY_CLEAR: {
      clearComposingState();
      break;
    }
    case FK_KEY_COMMIT_RAW: {
      if (!raw_ascii_.empty()) {
        committed = raw_ascii_;
        clearComposingState();
      } else {
        consumed = 0u;
      }
      break;
    }
    case FK_KEY_MOVE_CURSOR: {
      if (no_segment_edit_ || english_mode_active_ || pinyin_mode_active_ || track_a_broken_ ||
          !grid_ || (grid_->length() == 0 && reading_buf_.isEmpty())) {
        consumed = 0u;
        break;
      }
      if (!reading_buf_.isEmpty()) {
        std::string r = reading_buf_.composedString();
        if (hasRealMandarinUnigram(lm_, reading_buf_.syllable(), r)) {
          key_history_.push_back(KeyRecord{FK_KEY_SPACE, ' ', ev.flags});
          cur_syl_key_indices_.push_back(key_history_.size() - 1u);
          raw_ascii_.push_back(' ');
          shorthand_eligible_ = false;
          any_tone_typed_ = true;
          grid_->insertReading(r);
          grid_syl_key_indices_.push_back(cur_syl_key_indices_);
          cur_syl_key_indices_.clear();
          reading_buf_.clear();
        } else {
          consumed = 0u;
          break;
        }
      }
      const size_t len = grid_->length();
      if (len < 2u) {
        consumed = 0u;
        break;
      }
      if (ev.keycode == 0u) {
        if (!segment_cursor_active_ || edit_cursor_ >= len) {
          edit_cursor_ = len - 1u;
        } else if (edit_cursor_ > 0u) {
          --edit_cursor_;
        }
        segment_cursor_active_ = true;
      } else if (ev.keycode == 1u) {
        if (!segment_cursor_active_) {
          edit_cursor_ = 0u;
          segment_cursor_active_ = true;
        } else if (edit_cursor_ + 1u < len) {
          ++edit_cursor_;
        } else {
          edit_cursor_ = len;
          segment_cursor_active_ = false;
        }
      } else if (ev.keycode >= 0x100u) {
        const size_t target = static_cast<size_t>(ev.keycode - 0x100u);
        if (target < len) {
          edit_cursor_ = target;
          segment_cursor_active_ = true;
        } else {
          edit_cursor_ = len;
          segment_cursor_active_ = false;
        }
      } else {
        consumed = 0u;
        break;
      }
      grid_->setCursor(edit_cursor_);
      rebuildCandidates();
      break;
    }
    case FK_KEY_COMMIT_SENTENCE: {
      if (!raw_ascii_.empty()) {
        committed = !current_candidates_.empty()
                        ? current_candidates_[0].text
                        : (no_mixed_english_ ? rawToBopomofoFallback(raw_ascii_) : raw_ascii_);
        std::string hint = (track_r_won_top1_ && track_r_reading_display_.size() >= 3u)
                               ? track_r_reading_display_.substr(0, 3u)
                               : first_bopomofo_sym_;
        bool skip_global_zh =
            (!current_candidates_.empty() && current_candidates_[0].source == FK_CAND_CONTEXT_ASSOC);
        recordCommitLearning(committed, hint, skip_global_zh);
        clearComposingState();
      } else {
        consumed = 0u;
      }
      break;
    }
    case FK_KEY_SELECT_CANDIDATE: {
      uint32_t idx = ev.keycode;
      if (idx < current_candidates_.size()) {
        const auto& chosen = current_candidates_[idx];
        if (!no_segment_edit_ && !chosen.is_full_sentence && !chosen.node_reading.empty() &&
            !track_a_broken_ && grid_ && grid_->length() >= 2u) {
          const size_t seg_start = chosen.span_start;
          const size_t seg_end = chosen.span_end;
          const std::string chosen_reading = chosen.node_reading;
          const std::string chosen_text = chosen.text;
          grid_->overrideCandidate(
              seg_start,
              Formosa::Gramambular2::ReadingGrid::Candidate(chosen_reading, chosen_text),
              Formosa::Gramambular2::ReadingGrid::Node::OverrideType::kOverrideValueWithHighScore);
          segment_overrides_.erase(
              std::remove_if(segment_overrides_.begin(), segment_overrides_.end(),
                             [&](const SegmentOverride& ov) {
                               return ov.loc >= seg_start && ov.loc < seg_end;
                             }),
              segment_overrides_.end());
          segment_overrides_.push_back(SegmentOverride{seg_start, chosen_reading, chosen_text});
          edit_cursor_ = seg_end;
          if (edit_cursor_ >= grid_->length()) {
            edit_cursor_ = grid_->length();
            segment_cursor_active_ = false;
          } else {
            segment_cursor_active_ = true;
          }
          grid_->setCursor(edit_cursor_);
          rebuildCandidates();
        } else {
          std::vector<KeyRecord> tail_records;
          const bool preserve_tail_reading =
              !track_a_broken_ && !reading_buf_.isEmpty() && !shorthand_eligible_ &&
              grid_ && grid_->length() >= 1u && chosen.source == FK_CAND_ZHUYIN_FULL &&
              (no_toneless_shorthand_ ||
               !hasRealMandarinUnigram(lm_, reading_buf_.syllable(), reading_buf_.composedString()));
          const std::string saved_reading =
              preserve_tail_reading ? reading_buf_.composedString() : "";
          if (preserve_tail_reading) {
            std::vector<KeyRecord> raw_tail;
            for (size_t i = key_history_.size(); i > 0; --i) {
              const auto& rec = key_history_[i - 1];
              if (rec.event_type != FK_KEY_CHAR) break;
              char lc = static_cast<char>(std::tolower(static_cast<unsigned char>(rec.keycode)));
              if (zhuyin_layout_ == FK_ZHUYIN_STANDARD && ShorthandEngine::isDaqianToneKey(lc)) {
                break;
              }
              raw_tail.push_back(rec);
              if (raw_tail.size() >= 3u) break;
            }
            std::reverse(raw_tail.begin(), raw_tail.end());
            const auto* layout = reading_buf_.keyboardLayout();
            for (size_t start = 0; start < raw_tail.size(); ++start) {
              Formosa::Mandarin::BopomofoReadingBuffer probe(layout);
              bool ok = true;
              for (size_t k = start; k < raw_tail.size(); ++k) {
                char lc = static_cast<char>(
                    std::tolower(static_cast<unsigned char>(raw_tail[k].keycode)));
                if (!probe.isValidKey(lc)) {
                  ok = false;
                  break;
                }
                probe.combineKey(lc);
              }
              if (ok && probe.composedString() == saved_reading) {
                tail_records.assign(raw_tail.begin() + static_cast<ptrdiff_t>(start),
                                    raw_tail.end());
                break;
              }
            }
          }
          committed = chosen.text;
          std::string hint = (track_r_won_top1_ && track_r_reading_display_.size() >= 3u)
                                 ? track_r_reading_display_.substr(0, 3u)
                                 : first_bopomofo_sym_;
          if (!tail_records.empty() && raw_ascii_.size() > tail_records.size()) {
            const std::string saved_raw = raw_ascii_;
            raw_ascii_.resize(raw_ascii_.size() - tail_records.size());
            recordCommitLearning(committed, hint, chosen.source == FK_CAND_CONTEXT_ASSOC);
            raw_ascii_ = saved_raw;
          } else {
            recordCommitLearning(committed, hint, chosen.source == FK_CAND_CONTEXT_ASSOC);
          }
          clearComposingState();
          if (!tail_records.empty()) {
            for (const auto& rec : tail_records) {
              key_history_.push_back(rec);
              applySingleCharToState(static_cast<char>(rec.keycode), rec.flags);
            }
            if (track_a_broken_ || reading_buf_.composedString() != saved_reading) {
              clearComposingState();
            } else {
              rebuildCandidates();
            }
          }
        }
      } else {
        consumed = 0u;
      }
      break;
    }
    case FK_KEY_ENTER: {
      if (!raw_ascii_.empty()) {
        const bool strict_mid =
            no_toneless_shorthand_ && !track_a_broken_ && !reading_buf_.isEmpty() &&
            grid_->length() == 0 && hasAnyTonedMandarinUnigram(lm_, reading_buf_.syllable());
        bool appended_tail = false;
        if (strict_mid) {
          committed = reading_buf_.composedString();
        } else if (!current_candidates_.empty()) {
          committed = current_candidates_[0].text;
          if (!track_a_broken_ && !reading_buf_.isEmpty() && !shorthand_eligible_ &&
              current_candidates_[0].source != FK_CAND_RAW_FALLBACK &&
              (no_toneless_shorthand_ ||
               !hasRealMandarinUnigram(lm_, reading_buf_.syllable(), reading_buf_.composedString()))) {
            committed += reading_buf_.composedString();
            appended_tail = true;
          }
        } else if (no_mixed_english_) {
          committed = rawToBopomofoFallback(raw_ascii_);
        } else {
          committed = raw_ascii_;
        }
        std::string hint = (track_r_won_top1_ && track_r_reading_display_.size() >= 3u)
                               ? track_r_reading_display_.substr(0, 3u)
                               : first_bopomofo_sym_;
        bool skip_global_zh =
            appended_tail ||
            (!current_candidates_.empty() && current_candidates_[0].source == FK_CAND_CONTEXT_ASSOC);
        recordCommitLearning(committed, hint, skip_global_zh);
        clearComposingState();
      } else {
        consumed = 0u;
      }
      break;
    }
    case FK_KEY_BACKSPACE: {
      if (!key_history_.empty()) {
        std::vector<SegmentOverride> saved_ov = segment_overrides_;
        bool was_seg_edit = segment_cursor_active_;
        size_t saved_cursor = edit_cursor_;
        key_history_.pop_back();
        replayBuffer();
        segment_overrides_ = std::move(saved_ov);
        applySavedOverridesToGrid();
        if (was_seg_edit && !track_a_broken_ && reading_buf_.isEmpty() && grid_ && grid_->length() >= 2u) {
          edit_cursor_ = std::min(saved_cursor, grid_->length() - 1u);
          segment_cursor_active_ = true;
          grid_->setCursor(edit_cursor_);
        }
        rebuildCandidates();
      } else {
        consumed = 0u;
      }
      break;
    }
    case FK_KEY_SPACE: {
      if (raw_ascii_.empty()) {
        consumed = 0u;
        break;
      }
      if (english_mode_active_) {
        committed = (!current_candidates_.empty() ? current_candidates_[0].text : raw_ascii_) + " ";
        clearComposingState();
        break;
      }
      if (pinyin_mode_active_) {
        committed = !current_candidates_.empty() ? current_candidates_[0].text : raw_ascii_;
        recordCommitLearning(committed, "");
        clearComposingState();
        break;
      }
      // Deterministic Spacebar rule in Zhuyin mode:
      // 1. If Track A has a single uncommitted valid Tone-1 syllable (grid empty, reading_buf valid),
      //    Spacebar ALWAYS inputs Tone-1 (never accidentally commits 2-char shorthand on e.g. ㄅㄤ=幫).
      // 2. If Track A already has committed syllables in grid AND reading_buf has a valid Tone-1
      //    syllable (and we are not in pure multi-initial shorthand), Spacebar inputs Tone-1.
      bool is_single_valid_syllable =
          !track_a_broken_ && grid_->length() == 0 && !reading_buf_.isEmpty() &&
          hasRealMandarinUnigram(lm_, reading_buf_.syllable(), reading_buf_.composedString());
      bool is_multi_valid_tone1 =
          !track_a_broken_ && grid_->length() > 0 && !reading_buf_.isEmpty() &&
          hasRealMandarinUnigram(lm_, reading_buf_.syllable(), reading_buf_.composedString()) &&
          !(shorthand_eligible_ && !any_tone_typed_ && shorthand_syms_.size() >= 2 &&
            !current_candidates_.empty() &&
            current_candidates_[0].source == FK_CAND_ZHUYIN_SHORTHAND);
      bool can_be_tone1 =
          !(track_r_won_top1_ && !any_tone_typed_) &&
          !(strong_toneless_suppressed_track_r_ && !any_tone_typed_) &&
          (is_single_valid_syllable || is_multi_valid_tone1);
      if (can_be_tone1) {
        if (segment_cursor_active_ && grid_) {
          segment_cursor_active_ = false;
          edit_cursor_ = grid_->length();
          grid_->setCursor(edit_cursor_);
        }
        key_history_.push_back(KeyRecord{FK_KEY_SPACE, ' ', ev.flags});
        cur_syl_key_indices_.push_back(key_history_.size() - 1u);
        raw_ascii_.push_back(' ');
        shorthand_eligible_ = false;
        any_tone_typed_ = true;
        grid_->insertReading(reading_buf_.composedString());
        grid_syl_key_indices_.push_back(cur_syl_key_indices_);
        cur_syl_key_indices_.clear();
        reading_buf_.clear();
        rebuildCandidates();
      } else {
        const uint32_t space_repair_flag =
            (ev.flags & FK_FLAG_REPAIR_LEVEL_MASK) >> FK_FLAG_REPAIR_LEVEL_SHIFT;
        const uint32_t effective_repair =
            (space_repair_flag > 0u) ? space_repair_flag : neighbor_repair_level_;
        const bool only_raw_or_empty =
            current_candidates_.empty() ||
            current_candidates_[0].source == FK_CAND_RAW_FALLBACK;
        const bool invalid_completed_vowel =
            !track_a_broken_ && !reading_buf_.isEmpty() &&
            (reading_buf_.syllable().hasMiddleVowel() || reading_buf_.syllable().hasVowel()) &&
            !hasRealMandarinUnigram(lm_, reading_buf_.syllable(), reading_buf_.composedString());

        size_t fix_idx = 0u;
        char fix_ch = '\0';
        std::string fix_reading;
        if (zhuyin_layout_ == FK_ZHUYIN_STANDARD &&
            effective_repair >= FK_ZHUYIN_REPAIR_CONSERVATIVE &&
            invalid_completed_vowel &&
            (only_raw_or_empty || grid_->length() > 0u) &&
            tryDeadEndNeighborRepair(/*triggered_by_space=*/true, &fix_idx, &fix_ch,
                                     &fix_reading)) {
          std::vector<SegmentOverride> saved_ov = segment_overrides_;
          key_history_[fix_idx].keycode =
              static_cast<uint32_t>(static_cast<unsigned char>(fix_ch));
          key_history_.push_back(KeyRecord{FK_KEY_SPACE, ' ', ev.flags});
          replayBuffer();
          segment_overrides_ = std::move(saved_ov);
          applySavedOverridesToGrid();
          neighbor_repaired_ = true;
          rebuildCandidates();
          break;
        }
        const bool impossible_any_tone_tail =
            invalid_completed_vowel &&
            !hasAnyTonedMandarinUnigram(lm_, reading_buf_.syllable());
        if ((only_raw_or_empty && (invalid_completed_vowel || (track_a_broken_ && any_tone_typed_))) ||
            (grid_->length() > 0u && impossible_any_tone_tail)) {
          invalid_syllable_alert_ = true;
          break;
        }

        // Commit Top-1 candidate (full sentence, shorthand, mixed English, or literal Bopomofo)
        committed = !current_candidates_.empty()
                        ? current_candidates_[0].text
                        : (no_mixed_english_ ? rawToBopomofoFallback(raw_ascii_) : raw_ascii_);
        bool appended_tail = false;
        if (!current_candidates_.empty() && !track_a_broken_ && !reading_buf_.isEmpty() &&
            !shorthand_eligible_ &&
            current_candidates_[0].source != FK_CAND_RAW_FALLBACK &&
            (no_toneless_shorthand_ ||
             !hasRealMandarinUnigram(lm_, reading_buf_.syllable(), reading_buf_.composedString()))) {
          committed += reading_buf_.composedString();
          appended_tail = true;
        }
        std::string hint = (track_r_won_top1_ && track_r_reading_display_.size() >= 3u)
                               ? track_r_reading_display_.substr(0, 3u)
                               : first_bopomofo_sym_;
        bool skip_global_zh =
            appended_tail ||
            (!current_candidates_.empty() && current_candidates_[0].source == FK_CAND_CONTEXT_ASSOC);
        recordCommitLearning(committed, hint, skip_global_zh);
        clearComposingState();
      }
      break;
    }
    case FK_KEY_CHAR: {
      if (ev.keycode == 0u || ev.keycode > 0x7Fu) {
        consumed = 0u;
        break;
      }
      if (segment_cursor_active_ && grid_) {
        segment_cursor_active_ = false;
        edit_cursor_ = grid_->length();
        grid_->setCursor(edit_cursor_);
      }
      constexpr size_t kMaxComposingKeys = 128;
      if (key_history_.size() >= kMaxComposingKeys) {
        committed = !current_candidates_.empty()
                        ? current_candidates_[0].text
                        : (no_mixed_english_ ? rawToBopomofoFallback(raw_ascii_) : raw_ascii_);
        clearComposingState();
      }
      char ch = static_cast<char>(ev.keycode & 0x7Fu);
      uint8_t has_c = ((ev.flags & FK_FLAG_HAS_COORDS) != 0u &&
                       ev.norm_x >= 0.0f && ev.norm_x <= 1.0f &&
                       ev.norm_y >= 0.0f && ev.norm_y <= 1.0f)
                          ? 1u
                          : 0u;
      key_history_.push_back(
          KeyRecord{FK_KEY_CHAR, static_cast<uint32_t>(ch), ev.flags, ev.norm_x, ev.norm_y, has_c});
      applySingleCharToState(ch, ev.flags);
      rebuildCandidates();
      if (!english_mode_active_ && !pinyin_mode_active_ &&
          zhuyin_layout_ == FK_ZHUYIN_STANDARD &&
          !replaying_buffer_ && !neighbor_repaired_ && !invalid_syllable_alert_ &&
          track_a_broken_ && !track_r_won_top1_) {
        const char lower_c = static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));
        if (ShorthandEngine::isDaqianToneKey(lower_c) &&
            (current_candidates_.empty() ||
             current_candidates_[0].source == FK_CAND_RAW_FALLBACK)) {
          invalid_syllable_alert_ = true;
        }
      }
      break;
    }
    default:
      ++error_count_;
      return FK_ERR_INVALID_ARG;
  }

  populateResponse(out_resp, committed, consumed);

  auto t1 = SteadyClock::now();
  uint64_t us = static_cast<uint64_t>(
      std::chrono::duration_cast<std::chrono::microseconds>(t1 - t0).count());
  recordLatencyUs(us);
  return FK_OK;
}

fk_status_t KeyboardWanderEngine::predictNext(const char* preceding_utf8, size_t in_len,
                                       fk_response_t* out_resp) {
  if (!out_resp || !lm_) return FK_ERR_INVALID_ARG;
  arena_.reset();
  std::memset(out_resp, 0, sizeof(*out_resp));
  out_resp->armor_active = (user_db_ && user_db_->isLearningFrozen()) ? 1u : 0u;

  std::vector<std::string> results;
  std::unordered_set<std::string> seen;
  auto addPred = [&](const std::string& s) {
    if (s.empty() || results.size() >= 20) return;
    if (seen.insert(s).second) results.push_back(s);
  };

  // Extract last non-whitespace UTF-8 codepoint from preceding text
  std::string last_char;
  if (preceding_utf8 && in_len > 0) {
    size_t end = in_len;
    while (end > 0 && (preceding_utf8[end - 1] == ' ' || preceding_utf8[end - 1] == '\n' ||
                       preceding_utf8[end - 1] == '\t')) {
      --end;
    }
    if (end > 0) {
      size_t start = end - 1;
      while (start > 0 && (static_cast<unsigned char>(preceding_utf8[start]) & 0xC0) == 0x80) {
        --start;
      }
      last_char.assign(preceding_utf8 + start, end - start);
    }
  }

  // 1. Query zero-copy mmap AssociatedPhrasesV2 via zero-alloc binary search for Taiwan next-word continuations
  if (!last_char.empty() && assoc_mapped_.chars() && assoc_mapped_.length() > 0) {
    std::string query_char = last_char;
    std::vector<std::string> suffixes;
    lookupAssocSuffixesFast(query_char + "-", query_char, "", 0u, 8u, &suffixes);
    if (suffixes.empty() &&
        (opencc_.mode() == FK_OPENCC_TW_TO_S || opencc_.mode() == FK_OPENCC_TW_TO_SP)) {
      std::string trad_char;
      if (opencc_.convertWithModeChecked(FK_OPENCC_S_TO_TW, last_char, &trad_char) &&
          trad_char != last_char) {
        query_char = std::move(trad_char);
        lookupAssocSuffixesFast(query_char + "-", query_char, "", 0u, 8u, &suffixes);
      }
    }
    for (const auto& suffix : suffixes) {
      addPred(suffix);
      if (results.size() >= 8) break;
    }
  }

  // 2. High-frequency Taiwan conversational follow-up particles/pronouns
  static const char* kCommonFollowUps[] = {
      "的", "了", "是", "我", "在", "都", "嗎", "呢", "吧", "喔", "好", "對", "也", "就"};
  for (const char* w : kCommonFollowUps) {
    if (last_char != w) addPred(w);
    if (results.size() >= 12) break;
  }

  uint32_t n = static_cast<uint32_t>(std::min<size_t>(results.size(), FK_MAX_CANDIDATES));
  out_resp->candidate_count = n;
  for (uint32_t i = 0; i < n; ++i) {
    std::string disp = maybeConvertOutput(results[i]);
    out_resp->candidates[i].text = arena_.copyString(disp, &out_resp->candidates[i].text_len);
    out_resp->candidates[i].source = FK_CAND_ZHUYIN_FULL;
    out_resp->candidates[i].score = 1.0f - static_cast<float>(i) * 0.05f;
  }
  return FK_OK;
}

void KeyboardWanderEngine::lookupAssocSuffixesFast(const std::string& row_key_prefix,
                                                   const std::string& full_value_prefix,
                                                   const std::string& first_sym_filter,
                                                   size_t required_reading_index,
                                                   size_t max_results,
                                                   std::vector<std::string>* out) const {
  if (!out || max_results == 0 || row_key_prefix.empty() || !assoc_mapped_.chars() ||
      assoc_mapped_.length() == 0) {
    return;
  }
  const char* data = assoc_mapped_.chars();
  const size_t total = assoc_mapped_.length();
  constexpr std::string_view kPragma = "# format org.openvanilla.mcbopomofo.sorted\n";
  if (total < kPragma.size() || std::memcmp(data, kPragma.data(), kPragma.size()) != 0) {
    return;
  }
  const char* begin = data + kPragma.size();
  const char* end = data + total;

  auto lineStartOf = [begin](const char* pos) -> const char* {
    while (pos > begin && *(pos - 1) != '\n') --pos;
    return pos;
  };
  auto lineEndOf = [end](const char* pos) -> const char* {
    const char* nl = static_cast<const char*>(std::memchr(pos, '\n', static_cast<size_t>(end - pos)));
    return nl ? nl : end;
  };

  // Lower-bound binary search over sorted line starts for row_key_prefix
  const size_t key_len = row_key_prefix.size();
  const char* lo = begin;
  const char* hi = end;
  while (lo < hi) {
    const char* mid = lo + (hi - lo) / 2;
    const char* ls = lineStartOf(mid);
    const char* le = lineEndOf(ls);
    const size_t line_len = static_cast<size_t>(le - ls);
    const size_t cmp_len = std::min(line_len, key_len);
    int cmp = std::memcmp(ls, row_key_prefix.data(), cmp_len);
    if (cmp == 0 && line_len < key_len) cmp = -1;
    if (cmp < 0) {
      lo = (le < end) ? (le + 1) : end;
    } else {
      hi = ls;
    }
  }

  struct TopHit {
    double score;
    std::string suffix;
  };
  std::vector<TopHit> top;
  top.reserve(max_results + 1);
  const bool need_sym = !first_sym_filter.empty();

  const char* ptr = lo;
  while (ptr < end) {
    const char* eol = lineEndOf(ptr);
    const size_t line_len = static_cast<size_t>(eol - ptr);
    if (line_len < key_len || std::memcmp(ptr, row_key_prefix.data(), key_len) != 0) break;

    // Parse alternating value-reading pairs before ' ' without heap allocation
    const char* sp = static_cast<const char*>(std::memchr(ptr, ' ', line_len));
    if (sp && sp > ptr) {
      std::string value_tmp;
      value_tmp.reserve(32);
      size_t reading_idx = 0;
      bool sym_ok = !need_sym;
      bool in_value = true;
      const char* seg = ptr;
      for (const char* p = ptr; p <= sp; ++p) {
        if (p == sp || *p == '-') {
          const size_t seg_len = static_cast<size_t>(p - seg);
          if (in_value) {
            value_tmp.append(seg, seg_len);
            in_value = false;
          } else {
            if (need_sym && reading_idx == required_reading_index) {
              sym_ok = (seg_len >= first_sym_filter.size() &&
                        std::memcmp(seg, first_sym_filter.data(), first_sym_filter.size()) == 0);
            }
            ++reading_idx;
            in_value = true;
          }
          seg = p + 1;
        }
      }
      if (sym_ok && (!need_sym || reading_idx > required_reading_index) &&
          value_tmp.size() > full_value_prefix.size() &&
          value_tmp.rfind(full_value_prefix, 0) == 0) {
        const char* sc_ptr = sp + 1;
        while (sc_ptr < eol && *sc_ptr == ' ') ++sc_ptr;
        char num_buf[48];
        size_t num_len = std::min(static_cast<size_t>(eol - sc_ptr), sizeof(num_buf) - 1);
        std::memcpy(num_buf, sc_ptr, num_len);
        num_buf[num_len] = '\0';
        char* endp = nullptr;
        double sc = std::strtod(num_buf, &endp);
        if (endp != num_buf) {
          std::string sfx = value_tmp.substr(full_value_prefix.size());
          // Dedup against tiny top-K vector keeping higher score
          bool dup = false;
          for (auto& h : top) {
            if (h.suffix == sfx) {
              if (sc > h.score) h.score = sc;
              dup = true;
              break;
            }
          }
          if (!dup) {
            if (top.size() < max_results) {
              top.push_back(TopHit{sc, std::move(sfx)});
              std::sort(top.begin(), top.end(),
                        [](const TopHit& a, const TopHit& b) { return a.score > b.score; });
            } else if (sc > top.back().score) {
              top.back() = TopHit{sc, std::move(sfx)};
              std::sort(top.begin(), top.end(),
                        [](const TopHit& a, const TopHit& b) { return a.score > b.score; });
            }
          }
        }
      }
    }
    ptr = (eol < end) ? (eol + 1) : end;
  }

  for (auto& h : top) {
    out->push_back(std::move(h.suffix));
  }
}

KeyboardWanderEngine::TrackRResult KeyboardWanderEngine::evaluateTrackR() const {
  TrackRResult out;
  if (!lm_ || key_history_.empty()) return out;

  const auto* layout = Formosa::Mandarin::BopomofoKeyboardLayout::StandardLayout();
  Formosa::Mandarin::BopomofoReadingBuffer r_buf(layout);
  std::vector<std::string> r_readings;
  int reorder_count = 0;
  std::string leading_medial_reading;

  auto flushTone1 = [&](Formosa::Mandarin::BopomofoReadingBuffer& b) -> bool {
    if (b.isEmpty()) return true;
    std::string r = b.composedString();
    if (!hasRealMandarinUnigram(lm_, b.syllable(), r)) return false;
    r_readings.push_back(std::move(r));
    b.clear();
    return true;
  };

  for (const auto& rec : key_history_) {
    if (rec.event_type == FK_KEY_SPACE) {
      if (!r_buf.isEmpty() && !flushTone1(r_buf)) return out;
      continue;
    }
    if (rec.event_type != FK_KEY_CHAR) return out;
    char lower_ch = static_cast<char>(std::tolower(static_cast<unsigned char>(rec.keycode)));
    if (!r_buf.isValidKey(lower_ch)) return out;
    auto comps = layout->keyToComponents(lower_ch);
    if (comps.empty()) return out;

    Formosa::Mandarin::BPMF incoming(comps[0]);
    if (incoming.hasToneMarker()) {
      if (r_buf.isEmpty() || r_buf.hasToneMarker()) return out;
      r_buf.combineKey(lower_ch);
      std::string r = r_buf.composedString();
      if (!hasRealMandarinUnigram(lm_, r_buf.syllable(), r)) return out;
      r_readings.push_back(std::move(r));
      r_buf.clear();
      continue;
    }

    if (r_buf.isEmpty()) {
      r_buf.combineKey(lower_ch);
      continue;
    }

    Formosa::Mandarin::BPMF cur = r_buf.syllable();
    if (cur.isOverlappingWith(incoming)) {
      if (!flushTone1(r_buf)) return out;
      r_buf.combineKey(lower_ch);
      continue;
    }

    if (isComponentReverse(cur, incoming)) {
      Formosa::Mandarin::BPMF merged = cur + incoming;
      if (hasAnyTonedMandarinUnigram(lm_, merged)) {
        if (r_readings.empty() && !cur.hasConsonant() && !cur.hasVowel() && cur.hasMiddleVowel()) {
          leading_medial_reading = cur.composedString();
        }
        if (incoming.hasConsonant()) {
          out.has_consonant_reversal = true;
          // A consonant arriving AFTER a complete 2-symbol medial+vowel syllable (e.g. ㄨㄛ+ㄕ,
          // ㄨㄛ+ㄉ, ㄧㄝ+ㄒ, ㄧㄢ+ㄐ) is overwhelmingly a 2-syllable phrase (我是/我的/也許/研究)
          // rather than a 3-key single-syllable transposition (碩/多/些/間); keep Track R as fallback only.
          if (cur.hasMiddleVowel() && cur.hasVowel()) {
            out.has_medial_vowel_then_consonant = true;
          }
        }
        std::string merged_keys = layout->keySequenceFromSyllable(merged);
        if (merged_keys.empty()) return out;
        r_buf.clear();
        for (char mc : merged_keys) r_buf.combineKey(mc);
        ++reorder_count;
      } else {
        if (!flushTone1(r_buf)) return out;
        r_buf.combineKey(lower_ch);
      }
    } else {
      r_buf.combineKey(lower_ch);
    }
  }

  if (reorder_count <= 0) return out;

  static const char* kTones[5] = {"", "ˊ", "ˇ", "ˋ", "˙"};
  if (r_buf.isEmpty()) {
    if (r_readings.empty()) return out;
    Formosa::Gramambular2::ReadingGrid r_grid(lm_);
    r_grid.setReadingSeparator("-");
    for (const auto& r : r_readings) r_grid.insertReading(r);
    auto walk = r_grid.walk();
    if (walk.nodes.empty()) return out;
    out.total_score = 0.0;
    for (const auto& node : walk.nodes) {
      out.top_sentence += node->value();
      out.total_score += node->score();
      std::string nr = node->reading();
      for (char c : nr) {
        if (c != '-') out.reading_display.push_back(c);
      }
    }
    out.syllable_count = r_grid.length();
    if (r_grid.length() == 1u && !leading_medial_reading.empty()) {
      auto lead_unis = lm_->getUnigrams(leading_medial_reading);
      for (const auto& u : lead_unis) {
        if (!isRawBopomofoGlyph(u.value())) {
          out.alt_candidates.push_back(u.value() + out.top_sentence);
          break;
        }
      }
    }
    auto last_unis = lm_->getUnigrams(r_readings.back());
    std::string prefix_text;
    for (size_t i = 0; i + 1 < walk.nodes.size(); ++i) {
      prefix_text += walk.nodes[i]->value();
    }
    for (const auto& u : last_unis) {
      if (isRawBopomofoGlyph(u.value()) || u.value().rfind("MACRO@", 0) == 0) continue;
      if (walk.nodes.back()->spanningLength() == 1u) {
        std::string cand = prefix_text + u.value();
        if (cand != out.top_sentence) out.alt_candidates.push_back(std::move(cand));
      }
      if (out.alt_candidates.size() >= 8u) break;
    }
    out.valid = !out.top_sentence.empty();
    return out;
  }

  // Trailing syllable has no tone key yet (e.g. ㄍㄤㄨ -> ㄍㄨㄤ)
  std::string base = r_buf.composedString();
  struct ToneChoice {
    std::string reading;
    std::string text;
    double score;
  };
  std::vector<ToneChoice> choices;
  for (int t = 0; t < 5; ++t) {
    std::string tr = base + kTones[t];
    auto unis = lm_->getUnigrams(tr);
    for (const auto& u : unis) {
      if (isRawBopomofoGlyph(u.value()) || u.value().rfind("MACRO@", 0) == 0) continue;
      choices.push_back(ToneChoice{tr, u.value(), u.score()});
    }
  }
  if (choices.empty()) return out;
  std::sort(choices.begin(), choices.end(),
            [](const ToneChoice& a, const ToneChoice& b) { return a.score > b.score; });

  if (r_readings.empty()) {
    out.top_sentence = choices[0].text;
    out.total_score = choices[0].score;
    out.syllable_count = 1u;
    out.reading_display = base;
    for (size_t i = 1; i < choices.size() && out.alt_candidates.size() < 8u; ++i) {
      if (choices[i].text != out.top_sentence) {
        out.alt_candidates.push_back(choices[i].text);
      }
    }
    out.valid = true;
    return out;
  }

  Formosa::Gramambular2::ReadingGrid r_grid(lm_);
  r_grid.setReadingSeparator("-");
  for (const auto& r : r_readings) r_grid.insertReading(r);
  r_grid.insertReading(choices[0].reading);
  auto walk = r_grid.walk();
  if (walk.nodes.empty()) return out;
  out.total_score = 0.0;
  for (const auto& node : walk.nodes) {
    out.top_sentence += node->value();
    out.total_score += node->score();
  }
  for (const auto& r : r_readings) out.reading_display += r;
  out.reading_display += base;
  out.syllable_count = r_grid.length();
  out.valid = !out.top_sentence.empty();
  return out;
}

void KeyboardWanderEngine::applySavedOverridesToGrid() {
  if (track_a_broken_ || !grid_ || segment_overrides_.empty()) {
    segment_overrides_.clear();
    return;
  }
  std::vector<SegmentOverride> kept;
  for (const auto& ov : segment_overrides_) {
    if (ov.loc >= grid_->length() || ov.reading.empty()) continue;
    const auto& span = grid_->spans()[ov.loc];
    bool exists = false;
    for (size_t len = 1u; len <= span.maxLength(); ++len) {
      const auto& node = span.nodeOf(len);
      if (node && node->reading() == ov.reading) {
        exists = true;
        break;
      }
    }
    if (exists &&
        grid_->overrideCandidate(
            ov.loc,
            Formosa::Gramambular2::ReadingGrid::Candidate(ov.reading, ov.value),
            Formosa::Gramambular2::ReadingGrid::Node::OverrideType::kOverrideValueWithHighScore)) {
      kept.push_back(ov);
    }
  }
  segment_overrides_ = std::move(kept);
}

std::string KeyboardWanderEngine::extractFirstBopomofoSymbolFromCommitted(const std::string& committed) {
  if (committed.empty()) return "";
  unsigned char b0 = static_cast<unsigned char>(committed[0]);
  size_t clen = (b0 < 0x80u) ? 1u : ((b0 & 0xE0u) == 0xC0u) ? 2u : ((b0 & 0xF0u) == 0xE0u) ? 3u : 4u;
  if (clen > committed.size() || clen < 3u) return "";
  char buf[64];
  int32_t n = lookupReading(committed.data(), clen, buf, sizeof(buf));
  if (n >= 3) {
    std::string sym(buf, 3u);
    if (isRawBopomofoGlyph(sym)) return sym;
  }
  return "";
}

namespace {

bool isSingleCjkHanziUtf8(const std::string& s) {
  uint32_t cp = 0;
  return decodeSingleUtf8Codepoint(s.data(), s.size(), &cp) && isCjkHanziCodepoint(cp);
}

bool isGrammarStopChar(const std::string& s) {
  if (s.empty()) return true;
  static const char* const kStops[] = {
      "的", "了", "嗎", "呢", "吧", "啊", "哦", "喔", "嘛", "呀", "耶", "囉", "啦",
      "是", "在", "有", "把", "被", "讓", "給", "從", "就", "也", "都", "我", "你",
      "他", "她", "它", "這", "那",
  };
  for (const char* w : kStops) {
    if (s == w) return true;
  }
  return false;
}

bool isValidLmUnigram(const std::shared_ptr<Formosa::Gramambular2::LanguageModel>& lm,
                      const std::string& reading, const std::string& val) {
  if (!lm || reading.empty() || val.empty() || isRawBopomofoGlyph(val)) return false;
  auto unis = lm->getUnigrams(reading);
  for (const auto& u : unis) {
    if (u.value() == val) return true;
  }
  return false;
}

std::string resolveCanonicalSingleSylReading(const std::shared_ptr<Formosa::Gramambular2::LanguageModel>& lm,
                                             const std::string& raw_reading,
                                             const std::string& single_char) {
  if (!lm || raw_reading.empty() || raw_reading.find('-') != std::string::npos) return "";
  if (isValidLmUnigram(lm, raw_reading, single_char)) return raw_reading;
  if (raw_reading.find("ˊ") != std::string::npos || raw_reading.find("ˇ") != std::string::npos ||
      raw_reading.find("ˋ") != std::string::npos || raw_reading.find("˙") != std::string::npos) {
    return "";
  }
  static const char* const kTones[5] = {"", "ˊ", "ˇ", "ˋ", "˙"};
  std::string matched;
  int match_count = 0;
  for (int t = 0; t < 5; ++t) {
    std::string r = raw_reading + kTones[t];
    if (isValidLmUnigram(lm, r, single_char)) {
      matched = std::move(r);
      match_count++;
    }
  }
  return (match_count == 1) ? matched : "";
}

// Zero-allocation backward UTF-8 step returning the final valid codepoint slice of s.
std::string lastUtf8CharOf(const std::string& s) {
  if (s.empty()) return "";
  size_t end = s.size();
  size_t start = end - 1u;
  size_t steps = 0u;
  while (start > 0u && steps < 3u &&
         (static_cast<uint8_t>(s[start]) & 0xC0u) == 0x80u) {
    --start;
    ++steps;
  }
  uint32_t cp = 0;
  if (!decodeSingleUtf8Codepoint(s.data() + start, end - start, &cp)) return "";
  return s.substr(start, end - start);
}

}  // namespace

std::string KeyboardWanderEngine::toTraditionalIfSimplifiedMode(const std::string& s) {
  if (s.empty()) return s;
  if (opencc_.mode() == FK_OPENCC_TW_TO_S || opencc_.mode() == FK_OPENCC_TW_TO_SP) {
    std::string conv;
    if (opencc_.convertWithModeChecked(FK_OPENCC_S_TO_TW, s, &conv) && !conv.empty()) {
      return conv;
    }
  }
  return s;
}

bool KeyboardWanderEngine::buildContextualChainCandidate(
    const std::vector<std::string>& readings,
    const std::vector<WalkSegment>& segments,
    std::string* out_sentence,
    bool* out_promote_top1) {
  if (!out_sentence || !out_promote_top1 || !user_db_ || user_db_->isLearningFrozen() || !lm_) {
    return false;
  }
  // O(1) short-circuit: zero overhead on every keystroke when no zh_ctx habits exist.
  if (!user_db_->hasAnyInNs(IUserDb::kNsZhCtx)) return false;

  const size_t n_syl = readings.size();
  const size_t n_seg = segments.size();
  if (n_syl < 2u || n_syl > 16u || n_seg == 0u) return false;

  // Per-syllable lazy cache of valid LM unigram sets + static top-1 Hanzi to eliminate
  // redundant lm_->getUnigrams() calls across overlapping (i,j) spans.
  struct SylCache {
    bool loaded = false;
    std::unordered_set<std::string> valid_vals;
    std::string static_top1;
  };
  std::vector<SylCache> syl_cache(n_syl);
  auto ensureSylCache = [&](size_t idx) -> const SylCache& {
    auto& c = syl_cache[idx];
    if (!c.loaded) {
      c.loaded = true;
      auto unis = lm_->getUnigrams(readings[idx]);
      c.valid_vals.reserve(unis.size());
      for (const auto& u : unis) {
        const std::string& v = u.value();
        if (v.empty() || isRawBopomofoGlyph(v) || v.rfind("MACRO@", 0) == 0) continue;
        if (isSingleCjkHanziUtf8(v)) {
          if (c.static_top1.empty()) c.static_top1 = v;
          c.valid_vals.insert(v);
        }
      }
    }
    return c;
  };

  auto tryChainSpan = [&](size_t start_syl, size_t end_syl,
                          const std::string& prev_char_before_start,
                          std::string* out_chain, uint32_t* out_score) -> bool {
    const size_t span_len = end_syl - start_syl;
    if (span_len < 2u || span_len > 6u) return false;

    const auto& sc0 = ensureSylCache(start_syl);
    std::vector<std::string> seeds;
    seeds.reserve(10u);
    auto addSeed = [&](const std::string& c) {
      if (c.empty() || isGrammarStopChar(c)) return;
      if (sc0.valid_vals.find(c) == sc0.valid_vals.end()) return;
      if (std::find(seeds.begin(), seeds.end(), c) == seeds.end()) {
        seeds.push_back(c);
      }
    };

    const std::string& r0 = readings[start_syl];
    if (isSingleCjkHanziUtf8(prev_char_before_start) &&
        !isGrammarStopChar(prev_char_before_start)) {
      auto ctx0 = user_db_->queryByNsKey(
          IUserDb::kNsZhCtx, prev_char_before_start + "\x1f" + r0, 3u);
      for (const auto& h : ctx0) addSeed(h.first);
    }
    auto syl0 = user_db_->queryByNsKey(IUserDb::kNsZhSyl, r0, 8u);
    for (const auto& h : syl0) addSeed(h.first);
    if (!sc0.static_top1.empty()) addSeed(sc0.static_top1);

    // Bounded backtracking DFS (up to 4 branches per step, 32 node visits max) so competing
    // prefixes like 蔡->封 / 蔡->風 never dead-end and block valid chains like 蔡->峰->維
    // or rare-character chains like 蔡->峯->幃.
    uint32_t best_cnt = 0u;
    std::string best_str;
    size_t budget = 32u;
    std::vector<std::string> path;
    path.reserve(span_len);

    auto dfs = [&](auto&& self, size_t pos, uint32_t acc_cnt) -> void {
      if (budget == 0u) return;
      --budget;
      if (pos == end_syl) {
        if (acc_cnt > best_cnt) {
          best_cnt = acc_cnt;
          best_str.clear();
          for (const auto& ch : path) best_str += ch;
        }
        return;
      }
      const std::string& prev_c = path.back();
      if (isGrammarStopChar(prev_c)) return;
      auto hits = user_db_->queryByNsKey(
          IUserDb::kNsZhCtx, prev_c + "\x1f" + readings[pos], 4u);
      if (hits.empty()) return;
      const auto& sc = ensureSylCache(pos);
      for (const auto& h : hits) {
        if (budget == 0u) break;
        if (sc.valid_vals.find(h.first) == sc.valid_vals.end()) continue;
        path.push_back(h.first);
        self(self, pos + 1u, acc_cnt + h.second);
        path.pop_back();
      }
    };

    for (const auto& c0 : seeds) {
      if (budget == 0u) break;
      path.clear();
      path.push_back(c0);
      dfs(dfs, start_syl + 1u, 0u);
    }

    if (best_cnt == 0u || best_str.empty()) return false;
    *out_chain = std::move(best_str);
    *out_score = best_cnt;
    return true;
  };

  const std::string trad_prev1 = toTraditionalIfSimplifiedMode(preceding_prev1_);
  size_t best_seg_i = 0u;
  size_t best_seg_j = 0u;
  size_t best_span_syls = 0u;
  uint32_t best_cnt = 0u;
  bool best_promote = false;
  std::string best_chain;

  for (size_t i = 0u; i < n_seg; ++i) {
    const std::string prev_char =
        (i == 0u) ? trad_prev1 : lastUtf8CharOf(segments[i - 1u].value);
    for (size_t j = i; j < n_seg; ++j) {
      const size_t start_syl = segments[i].start;
      const size_t end_syl = segments[j].start + segments[j].len;
      if (end_syl <= start_syl || end_syl > n_syl) continue;
      const size_t span_syls = end_syl - start_syl;
      if (span_syls < 2u || span_syls > 6u) continue;
      const size_t covered_nodes = j - i + 1u;

      bool promote = false;
      if (covered_nodes == 1u) {
        if (n_seg != 1u) continue;
        promote = false;
      } else {
        promote = true;
      }

      std::string orig_span;
      for (size_t s = i; s <= j; ++s) orig_span += segments[s].value;

      std::string chain_str;
      uint32_t chain_cnt = 0u;
      if (!tryChainSpan(start_syl, end_syl, prev_char, &chain_str, &chain_cnt)) continue;
      if (chain_str == orig_span) continue;

      const bool better =
          (best_span_syls == 0u) ||
          (promote && !best_promote) ||
          (promote == best_promote &&
           (span_syls > best_span_syls ||
            (span_syls == best_span_syls && chain_cnt > best_cnt)));
      if (better) {
        best_seg_i = i;
        best_seg_j = j;
        best_span_syls = span_syls;
        best_cnt = chain_cnt;
        best_promote = promote;
        best_chain = std::move(chain_str);
      }
    }
  }

  if (best_span_syls == 0u || best_chain.empty()) return false;
  std::string full;
  for (size_t s = 0u; s < n_seg; ++s) {
    if (s == best_seg_i) {
      full += best_chain;
      s = best_seg_j;
    } else {
      full += segments[s].value;
    }
  }
  *out_sentence = std::move(full);
  *out_promote_top1 = best_promote;
  return true;
}

void KeyboardWanderEngine::recordCommitLearning(const std::string& committed,
                                                const std::string& first_sym_hint,
                                                bool skip_global_zh) {
  if (committed.empty() || armor_mode_ || !user_db_ || user_db_->isLearningFrozen() ||
      english_mode_active_) {
    return;
  }
  if (!skip_global_zh) {
    user_db_->recordSelection(pinyin_mode_active_ ? "py" : "zh", raw_ascii_, committed);
  }
  for (const auto& ov : segment_overrides_) {
    user_db_->recordSelection("zh", ov.reading, ov.value);
  }
  if (!pinyin_mode_active_ && lm_ && isSingleCjkHanziUtf8(committed)) {
    const std::string trad_committed = toTraditionalIfSimplifiedMode(committed);
    const std::string canon_r =
        resolveCanonicalSingleSylReading(lm_, active_reading_key_, trad_committed);
    if (!canon_r.empty()) {
      user_db_->recordSelection(IUserDb::kNsZhSyl, canon_r, trad_committed);
      const std::string trad_prev1 = toTraditionalIfSimplifiedMode(preceding_prev1_);
      if (isSingleCjkHanziUtf8(trad_prev1) && !isGrammarStopChar(trad_prev1)) {
        user_db_->recordSelection(IUserDb::kNsZhCtx, trad_prev1 + "\x1f" + canon_r, trad_committed);
      }
    }
  }
  if (!pinyin_mode_active_ && (!preceding_prev2_.empty() || !preceding_prev1_.empty())) {
    std::string sym0;
    if (first_sym_hint.size() >= 3u && isRawBopomofoGlyph(first_sym_hint.substr(0, 3u))) {
      sym0 = first_sym_hint.substr(0, 3u);
    } else {
      sym0 = extractFirstBopomofoSymbolFromCommitted(committed);
    }
    if (!sym0.empty()) {
      if (!preceding_prev2_.empty()) {
        user_db_->recordSelection("ctx2", preceding_prev2_ + "\x1f" + sym0, committed);
      }
      if (!preceding_prev1_.empty()) {
        user_db_->recordSelection("ctx1", preceding_prev1_ + "\x1f" + sym0, committed);
      }
    }
  }
  std::string combined = preceding_prev2_.empty() ? (preceding_prev1_ + committed) : (preceding_prev2_ + committed);
  extractLastTwoNonSpaceUtf8Chars(combined.data(), combined.size(), &preceding_prev1_, &preceding_prev2_);
}

int32_t KeyboardWanderEngine::lookupReading(const char* utf8_char, size_t in_len, char* utf8_out,
                                     size_t out_capacity) {
  if (!utf8_char || !utf8_out || out_capacity == 0) return FK_ERR_INVALID_ARG;
  utf8_out[0] = '\0';
  uint32_t target_cp = 0;
  if (!decodeSingleUtf8Codepoint(utf8_char, in_len, &target_cp)) return 0;

  if (!reading_index_built_ && mcb_mapped_.chars() && mcb_mapped_.length() > 0) {
    reading_index_built_ = true;
    struct TempRec {
      uint32_t cp;
      uint32_t off;
      uint16_t len;
      float score;
    };
    std::vector<TempRec> tmp;
    tmp.reserve(26000);
    const char* base = mcb_mapped_.chars();
    const char* p = base;
    const char* end = base + mcb_mapped_.length();
    while (p < end) {
      const char* nl = static_cast<const char*>(std::memchr(p, '\n', static_cast<size_t>(end - p)));
      const char* line_end = nl ? nl : end;
      if (line_end > p && p[0] != '#' && p[0] != '_') {
        const char* sp1 = static_cast<const char*>(std::memchr(p, ' ', static_cast<size_t>(line_end - p)));
        if (sp1 && sp1 > p && !std::memchr(p, '-', static_cast<size_t>(sp1 - p))) {
          const char* w_start = sp1 + 1;
          const char* sp2 = static_cast<const char*>(std::memchr(w_start, ' ', static_cast<size_t>(line_end - w_start)));
          if (sp2 && sp2 > w_start) {
            size_t w_len = static_cast<size_t>(sp2 - w_start);
            uint32_t cp = 0;
            if (decodeSingleUtf8Codepoint(w_start, w_len, &cp) &&
                !(cp >= 0x3105u && cp <= 0x312Fu) && !(cp >= 0x02C7u && cp <= 0x02D9u)) {
              float sc = -100.0f;
              const char* s_start = sp2 + 1;
              if (s_start < line_end) {
                size_t slen = std::min<size_t>(static_cast<size_t>(line_end - s_start), 31u);
                char num_buf[32];
                std::memcpy(num_buf, s_start, slen);
                num_buf[slen] = '\0';
                sc = std::strtof(num_buf, nullptr);
              }
              size_t r_len = static_cast<size_t>(sp1 - p);
              if (r_len > 0 && r_len <= 64u) {
                tmp.push_back(TempRec{cp, static_cast<uint32_t>(p - base), static_cast<uint16_t>(r_len), sc});
              }
            }
          }
        }
      }
      p = nl ? (nl + 1) : end;
    }
    std::sort(tmp.begin(), tmp.end(), [](const TempRec& a, const TempRec& b) {
      if (a.cp != b.cp) return a.cp < b.cp;
      return a.score > b.score;
    });
    char_readings_.clear();
    char_readings_.reserve(24000);
    for (const auto& rec : tmp) {
      if (char_readings_.empty() || char_readings_.back().codepoint != rec.cp) {
        char_readings_.push_back(CharReadingEntry{rec.cp, rec.off, rec.len});
      }
    }
    char_readings_.shrink_to_fit();
  }

  auto it = std::lower_bound(
      char_readings_.begin(), char_readings_.end(), target_cp,
      [](const CharReadingEntry& e, uint32_t cp) { return e.codepoint < cp; });
  if (it == char_readings_.end() || it->codepoint != target_cp) return 0;
  if (static_cast<size_t>(it->reading_len) + 1u > out_capacity) return FK_ERR_OOM;
  std::memcpy(utf8_out, mcb_mapped_.chars() + it->reading_off, it->reading_len);
  utf8_out[it->reading_len] = '\0';
  return static_cast<int32_t>(it->reading_len);
}

fk_status_t KeyboardWanderEngine::loadPinyinDict(const fk_asset_ref_t& ref) {
  ReadOnlyMappedFile py_map;
  if (!openAsset(ref, &py_map)) {
    ++error_count_;
    return FK_ERR_LOAD_FAILED;
  }
  if (!pinyin_.load(std::move(py_map))) {
    ++error_count_;
    return FK_ERR_LOAD_FAILED;
  }
  return FK_OK;
}

void KeyboardWanderEngine::setPinyinConfig(uint32_t scheme, uint32_t fuzzy_mask) {
  pinyin_scheme_ = (scheme <= FK_PINYIN_GUOBIAO) ? scheme : FK_PINYIN_FULL;
  pinyin_fuzzy_mask_ = fuzzy_mask;
  if (pinyin_mode_active_ && !raw_ascii_.empty()) {
    rebuildCandidates();
  }
}

void KeyboardWanderEngine::setZhuyinLayout(uint32_t layout) {
  uint32_t norm = (layout <= FK_ZHUYIN_HSU) ? layout : FK_ZHUYIN_STANDARD;
  if (norm == zhuyin_layout_) return;
  zhuyin_layout_ = norm;
  const Formosa::Mandarin::BopomofoKeyboardLayout* mcb_layout =
      Formosa::Mandarin::BopomofoKeyboardLayout::StandardLayout();
  if (zhuyin_layout_ == FK_ZHUYIN_ETEN26) {
    mcb_layout = Formosa::Mandarin::BopomofoKeyboardLayout::ETen26Layout();
  } else if (zhuyin_layout_ == FK_ZHUYIN_HSU) {
    mcb_layout = Formosa::Mandarin::BopomofoKeyboardLayout::HsuLayout();
  }
  reading_buf_.setKeyboardLayout(mcb_layout);
  toneless_buf_.setKeyboardLayout(mcb_layout);
  clearComposingState();
}

std::string KeyboardWanderEngine::rawToBopomofoFallback(const std::string& raw) const {
  if (zhuyin_layout_ == FK_ZHUYIN_STANDARD) {
    return daqianAsciiToBopomofo(raw);
  }
  if (!reading_buf_.isEmpty()) {
    return reading_buf_.composedString();
  }
  return raw;
}

fk_status_t KeyboardWanderEngine::decodeGlide(const float* xs, const float* ys, size_t point_count,
                                       uint32_t sensitivity, uint32_t flags,
                                       fk_response_t* out_resp) {
  if (!xs || !ys || !out_resp) return FK_ERR_INVALID_ARG;
  arena_.reset();
  std::memset(out_resp, 0, sizeof(fk_response_t));
  out_resp->armor_active = (user_db_ && user_db_->isLearningFrozen()) ? 1u : 0u;
  if (!symspell_.isLoaded() || point_count < 2) {
    out_resp->committed_text = arena_.copyString("", &out_resp->committed_len);
    out_resp->composing_text = arena_.copyString("", &out_resp->composing_len);
    return FK_OK;
  }

  auto t0 = SteadyClock::now();
  SymSpellMmapEngine::Suggestion sugs[10];
  size_t count = symspell_.decodeGlide(xs, ys, point_count, sensitivity, sugs, 10);
  const bool shift = (flags & FK_FLAG_SHIFT) != 0u;
  std::string raw_hint = shift ? "A" : "a";

  uint32_t out_n = 0;
  for (size_t i = 0; i < count && out_n < FK_MAX_CANDIDATES; ++i) {
    std::string w = shift ? applyShiftCase(std::string(sugs[i].word), raw_hint)
                          : std::string(sugs[i].word);
    out_resp->candidates[out_n].text = arena_.copyString(w, &out_resp->candidates[out_n].text_len);
    out_resp->candidates[out_n].source = FK_CAND_ENGLISH_FUZZY;
    out_resp->candidates[out_n].score = static_cast<float>(sugs[i].log_freq_x100) / 1000.0f;
    ++out_n;
  }
  out_resp->candidate_count = out_n;
  out_resp->consumed = (out_n > 0) ? 1u : 0u;
  if (out_n > 0) {
    std::string top(out_resp->candidates[0].text, out_resp->candidates[0].text_len);
    out_resp->committed_text = arena_.copyString(top, &out_resp->committed_len);
  } else {
    out_resp->committed_text = arena_.copyString("", &out_resp->committed_len);
  }
  out_resp->composing_text = arena_.copyString("", &out_resp->composing_len);

  auto t1 = SteadyClock::now();
  recordLatencyUs(static_cast<uint64_t>(
      std::chrono::duration_cast<std::chrono::microseconds>(t1 - t0).count()));
  return FK_OK;
}

void KeyboardWanderEngine::ensureZhuyinSyllableIndex() {
  if (zhuyin_syllable_index_built_ || !mcb_mapped_.isOpen()) return;
  zhuyin_syllable_index_built_ = true;

  std::unordered_map<std::string, ZhuyinSyllableEntry> best_by_syl;
  best_by_syl.reserve(1600);

  const char* data = mcb_mapped_.chars();
  const size_t total = mcb_mapped_.length();
  size_t pos = 0;
  while (pos < total) {
    size_t line_end = pos;
    while (line_end < total && data[line_end] != '\n') ++line_end;
    size_t len = line_end - pos;
    if (len > 0 && data[pos + len - 1] == '\r') --len;
    if (len > 0 && data[pos] != '#' && data[pos] != '_') {
      const char* line = data + pos;
      size_t sp1 = 0;
      while (sp1 < len && line[sp1] != ' ' && line[sp1] != '\t') ++sp1;
      if (sp1 > 0 && sp1 < len) {
        // Single-syllable entries have no '-' separator
        bool has_dash = false;
        for (size_t k = 0; k < sp1; ++k) {
          if (line[k] == '-') {
            has_dash = true;
            break;
          }
        }
        if (!has_dash) {
          size_t v_start = sp1;
          while (v_start < len && (line[v_start] == ' ' || line[v_start] == '\t')) ++v_start;
          size_t v_end = v_start;
          while (v_end < len && line[v_end] != ' ' && line[v_end] != '\t') ++v_end;
          if (v_end > v_start) {
            std::string val(line + v_start, v_end - v_start);
            if (!isRawBopomofoGlyph(val)) {
              size_t s_start = v_end;
              while (s_start < len && (line[s_start] == ' ' || line[s_start] == '\t')) ++s_start;
              float score = -8.0f;
              if (s_start < len) {
                char num_buf[32];
                size_t slen = std::min<size_t>(len - s_start, sizeof(num_buf) - 1u);
                std::memcpy(num_buf, line + s_start, slen);
                num_buf[slen] = '\0';
                score = std::strtof(num_buf, nullptr);
              }
              std::string reading_key(line, sp1);
              auto it = best_by_syl.find(reading_key);
              if (it != best_by_syl.end()) {
                if (score > it->second.best_score) {
                  it->second.best_score = score;
                }
              } else {
                auto syl = Formosa::Mandarin::BPMF::FromComposedString(reading_key);
                if (!syl.isEmpty() && isStandaloneValidBopomofo(syl)) {
                  best_by_syl.emplace(std::move(reading_key),
                                      ZhuyinSyllableEntry{syl, score, syl.hasToneMarker()});
                }
              }
            }
          }
        }
      }
    }
    pos = (line_end < total) ? (line_end + 1) : total;
  }

  zhuyin_syllables_.clear();
  zhuyin_syllables_.reserve(best_by_syl.size());
  for (const auto& kv : best_by_syl) {
    zhuyin_syllables_.push_back(kv.second);
  }
}

fk_status_t KeyboardWanderEngine::decodeZhuyinGlide(const float* xs, const float* ys, size_t point_count,
                                             uint32_t sensitivity, uint32_t flags,
                                             fk_response_t* out_resp) {
  if (!xs || !ys || !out_resp) return FK_ERR_INVALID_ARG;
  if (!lm_ || !grid_) return FK_ERR_NOT_READY;
  if (point_count < 2) {
    populateResponse(out_resp, "", 0u);
    return FK_OK;
  }

  auto t0 = SteadyClock::now();
  ensureZhuyinSyllableIndex();
  if (zhuyin_syllables_.empty()) {
    populateResponse(out_resp, "", 0u);
    return FK_OK;
  }

  const bool is_standard = (zhuyin_layout_ == FK_ZHUYIN_STANDARD);
  const Formosa::Mandarin::BopomofoKeyboardLayout* layout = reading_buf_.keyboardLayout();
  if (!layout) {
    populateResponse(out_resp, "", 0u);
    return FK_OK;
  }

  // Normalized key center lookup for active Zhuyin grid (4x10 Daqian or 3-row QWERTY ETen26/Hsu26)
  auto keyCenter = [&](char ch, float* ox, float* oy) -> bool {
    char c = static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));
    if (is_standard) {
      static constexpr const char* kDaqianRows[4] = {
          "1234567890",
          "qwertyuiop",
          "asdfghjkl;",
          "zxcvbnm,./",
      };
      for (int r = 0; r < 4; ++r) {
        for (int col = 0; col < 10; ++col) {
          if (kDaqianRows[r][col] == c) {
            *ox = (static_cast<float>(col) + 0.5f) / 10.0f;
            *oy = (static_cast<float>(r) + 0.5f) / 4.0f;
            return true;
          }
        }
      }
      if (c == '-') {
        *ox = 0.65f;
        *oy = 1.05f;
        return true;
      }
      return false;
    } else {
      static constexpr float kQx[26] = {
          0.10f, 0.60f, 0.40f, 0.30f, 0.25f, 0.40f, 0.50f, 0.60f, 0.75f, 0.70f,
          0.80f, 0.90f, 0.80f, 0.70f, 0.85f, 0.95f, 0.05f, 0.35f, 0.20f, 0.45f,
          0.65f, 0.50f, 0.15f, 0.30f, 0.55f, 0.20f,
      };
      static constexpr float kQy[26] = {
          0.50f, 0.83f, 0.83f, 0.50f, 0.17f, 0.50f, 0.50f, 0.50f, 0.17f, 0.50f,
          0.50f, 0.50f, 0.83f, 0.83f, 0.17f, 0.17f, 0.17f, 0.17f, 0.50f, 0.17f,
          0.17f, 0.83f, 0.17f, 0.83f, 0.17f, 0.83f,
      };
      if (c >= 'a' && c <= 'z') {
        *ox = kQx[c - 'a'];
        *oy = kQy[c - 'a'];
        return true;
      }
      return false;
    }
  };

  const float y_scale = is_standard ? 4.4f : 3.5f;
  auto distSqUnits = [&](float x1, float y1, float x2, float y2) -> float {
    float dx = (x1 - x2) * 10.0f;
    float dy = (y1 - y2) * y_scale;
    return dx * dx + dy * dy;
  };

  // Downsample stroke to <= 40 evenly spaced points
  constexpr size_t kMaxPts = 40;
  float px[kMaxPts];
  float py[kMaxPts];
  size_t npts = 0;
  if (point_count <= kMaxPts) {
    for (size_t i = 0; i < point_count; ++i) {
      px[i] = std::clamp(xs[i], 0.0f, 1.0f);
      py[i] = std::clamp(ys[i], 0.0f, 1.05f);
    }
    npts = point_count;
  } else {
    for (size_t i = 0; i < kMaxPts; ++i) {
      size_t idx = (i * (point_count - 1)) / (kMaxPts - 1);
      px[i] = std::clamp(xs[idx], 0.0f, 1.0f);
      py[i] = std::clamp(ys[idx], 0.0f, 1.05f);
    }
    npts = kMaxPts;
  }

  float total_len = 0.0f;
  for (size_t i = 1; i < npts; ++i) {
    total_len += std::sqrt(distSqUnits(px[i], py[i], px[i - 1], py[i - 1]));
  }
  if (total_len < 0.65f) {
    populateResponse(out_resp, "", 0u);
    return FK_OK;
  }

  // Salient corners so 3-key syllables (e.g. ㄋ->ㄧ->ˇ) beat 2-key shortcuts cleanly
  size_t corners[8];
  size_t corner_count = 0;
  for (size_t i = 2; i + 2 < npts && corner_count < 8; ++i) {
    float vx1 = (px[i] - px[i - 2]) * 10.0f;
    float vy1 = (py[i] - py[i - 2]) * y_scale;
    float vx2 = (px[i + 2] - px[i]) * 10.0f;
    float vy2 = (py[i + 2] - py[i]) * y_scale;
    float m1 = std::sqrt(vx1 * vx1 + vy1 * vy1);
    float m2 = std::sqrt(vx2 * vx2 + vy2 * vy2);
    if (m1 > 0.35f && m2 > 0.35f) {
      float cos_a = (vx1 * vx2 + vy1 * vy2) / (m1 * m2);
      if (cos_a < 0.45f && (corner_count == 0 || i - corners[corner_count - 1] >= 2)) {
        corners[corner_count++] = i;
      }
    }
  }

  const float end_tol_sq = (sensitivity == 0u) ? (1.15f * 1.15f)
                           : (sensitivity == 2u) ? (1.65f * 1.65f)
                                                 : (1.40f * 1.40f);
  const float mid_tol_sq = (sensitivity == 0u) ? (1.35f * 1.35f)
                           : (sensitivity == 2u) ? (1.95f * 1.95f)
                                                 : (1.65f * 1.65f);

  const ZhuyinSyllableEntry* best_entry = nullptr;
  std::string best_keys;
  float best_rank = -1e9f;

  for (const auto& entry : zhuyin_syllables_) {
    std::string ks = layout->keySequenceFromSyllable(entry.bpmf);
    if (ks.size() < 2 || ks.size() > 4) continue;

    float kx[4];
    float ky[4];
    bool ok = true;
    for (size_t i = 0; i < ks.size(); ++i) {
      if (!keyCenter(ks[i], &kx[i], &ky[i])) {
        ok = false;
        break;
      }
    }
    if (!ok) continue;

    float d_start = distSqUnits(kx[0], ky[0], px[0], py[0]);
    if (d_start > end_tol_sq) continue;
    float d_end = distSqUnits(kx[ks.size() - 1], ky[ks.size() - 1], px[npts - 1], py[npts - 1]);
    if (d_end > end_tol_sq) continue;

    float syl_len = 0.0f;
    for (size_t i = 1; i < ks.size(); ++i) {
      syl_len += std::sqrt(distSqUnits(kx[i], ky[i], kx[i - 1], ky[i - 1]));
    }
    if (syl_len < total_len * 0.45f || syl_len > total_len * 1.85f + 1.4f) continue;

    float err_sum = std::sqrt(d_start) * 1.45f + std::sqrt(d_end) * 1.45f;
    size_t cursor = 0;
    bool mid_fail = false;
    for (size_t i = 1; i + 1 < ks.size(); ++i) {
      float best_d2 = 1e9f;
      size_t best_p = cursor;
      for (size_t p = cursor; p < npts; ++p) {
        float d2 = distSqUnits(kx[i], ky[i], px[p], py[p]);
        if (d2 < best_d2) {
          best_d2 = d2;
          best_p = p;
        }
      }
      if (best_d2 > mid_tol_sq) {
        mid_fail = true;
        break;
      }
      err_sum += std::sqrt(best_d2) * 1.1f;
      cursor = best_p;
    }
    if (mid_fail) continue;

    float corner_pen = 0.0f;
    for (size_t ci = 0; ci < corner_count; ++ci) {
      float min_cd2 = 1e9f;
      for (size_t i = 0; i < ks.size(); ++i) {
        float d2 = distSqUnits(kx[i], ky[i], px[corners[ci]], py[corners[ci]]);
        if (d2 < min_cd2) min_cd2 = d2;
      }
      if (min_cd2 > 1.25f * 1.25f) {
        corner_pen += std::sqrt(min_cd2) * 1.25f;
      }
    }

    float avg_err = err_sum / static_cast<float>(ks.size());
    float len_pen = std::fabs(syl_len - total_len) / std::max(total_len, 1.0f);
    // entry.best_score is negative log10 probability (~ -1.5 for common, -7.0 for rare)
    float freq_term = (entry.best_score + 8.0f) * 0.22f;
    float rank = freq_term - avg_err * 2.1f - len_pen * 1.6f - corner_pen * 0.9f;
    if (rank > best_rank) {
      best_rank = rank;
      best_entry = &entry;
      best_keys = ks;
    }
  }

  if (!best_entry || best_keys.empty()) {
    populateResponse(out_resp, "", 0u);
    return FK_OK;
  }

  // Feed the decoded syllable's keys into the live McBopomofo sentence composing engine!
  if (english_mode_active_ || pinyin_mode_active_ || track_a_broken_) {
    clearComposingState();
  }
  constexpr size_t kMaxGlideComposingKeys = 128u;
  if (key_history_.size() + best_keys.size() + 1u > kMaxGlideComposingKeys) {
    populateResponse(out_resp, "", 0u);
    return FK_OK;
  }
  // If an incomplete tap fragment sits in reading_buf_, finalize if valid or clear it cleanly
  // so the glided syllable never smashes into a partial tap or wipes grid_.
  if (!reading_buf_.isEmpty()) {
    std::string partial_r = reading_buf_.composedString();
    if (hasRealMandarinUnigram(lm_, reading_buf_.syllable(), partial_r)) {
      uint32_t safe_sp = (flags & ~FK_FLAG_ENGLISH_MODE & ~FK_FLAG_PINYIN_MODE) | FK_FLAG_NO_MIXED_ENGLISH;
      key_history_.push_back(KeyRecord{FK_KEY_SPACE, ' ', safe_sp});
      raw_ascii_.push_back(' ');
      shorthand_eligible_ = false;
      any_tone_typed_ = true;
      grid_->insertReading(partial_r);
      reading_buf_.clear();
    } else {
      reading_buf_.clear();
    }
  }
  uint32_t safe_flags = (flags & ~FK_FLAG_ENGLISH_MODE & ~FK_FLAG_PINYIN_MODE) | FK_FLAG_NO_MIXED_ENGLISH;
  for (char c : best_keys) {
    key_history_.push_back(KeyRecord{FK_KEY_CHAR, static_cast<uint32_t>(c), safe_flags});
    applySingleCharToState(c, safe_flags);
  }
  // If decoded syllable is Tone-1 (no tone key), finalize it into ReadingGrid via Space (1st tone)
  if (!best_entry->has_tone_key && !track_a_broken_ && !reading_buf_.isEmpty()) {
    std::string r = reading_buf_.composedString();
    if (hasRealMandarinUnigram(lm_, reading_buf_.syllable(), r)) {
      key_history_.push_back(KeyRecord{FK_KEY_SPACE, ' ', safe_flags});
      raw_ascii_.push_back(' ');
      shorthand_eligible_ = false;
      any_tone_typed_ = true;
      grid_->insertReading(r);
      reading_buf_.clear();
    }
  }
  rebuildCandidates();
  populateResponse(out_resp, "", 1u);

  auto t1 = SteadyClock::now();
  recordLatencyUs(static_cast<uint64_t>(
      std::chrono::duration_cast<std::chrono::microseconds>(t1 - t0).count()));
  return FK_OK;
}

int32_t KeyboardWanderEngine::lookupPinyin(const char* utf8_char, size_t in_len, char* utf8_out,
                                    size_t out_capacity) {
  if (!utf8_char || !utf8_out || out_capacity == 0) return FK_ERR_INVALID_ARG;
  utf8_out[0] = '\0';
  char bpmf_buf[64];
  int32_t n = lookupReading(utf8_char, in_len, bpmf_buf, sizeof(bpmf_buf));
  if (n <= 0) return n;
  auto syl = Formosa::Mandarin::BPMF::FromComposedString(std::string(bpmf_buf, static_cast<size_t>(n)));
  if (syl.isEmpty()) return 0;
  std::string py = syl.HanyuPinyinString(false, false);
  if (py.empty()) return 0;
  if (py.size() + 1u > out_capacity) return FK_ERR_OOM;
  std::memcpy(utf8_out, py.data(), py.size());
  utf8_out[py.size()] = '\0';
  return static_cast<int32_t>(py.size());
}

void KeyboardWanderEngine::applyOverlayDict(const OverlayDict& dict,
                                            const std::string& reading_key,
                                            float weight_scale,
                                            bool is_dictpatch,
                                            std::vector<std::string>* protected_texts) {
  std::vector<OverlayHit> hits;
  dict.lookup(reading_key, style_profile_, &hits);
  if (hits.empty()) return;

  auto isProtected = [&](const std::string& t) -> bool {
    if (!protected_texts) return false;
    return std::find(protected_texts->begin(), protected_texts->end(), t) !=
           protected_texts->end();
  };

  for (const auto& hit : hits) {
    std::string phrase(hit.text);
    if (phrase.empty()) continue;

    if (hit.action == kOverlayActionBlock) {
      if (!is_dictpatch && isProtected(phrase)) continue;
      current_candidates_.erase(
          std::remove_if(current_candidates_.begin(), current_candidates_.end(),
                         [&](const CandItem& c) { return c.text == phrase; }),
          current_candidates_.end());
      if (is_dictpatch && protected_texts) {
        protected_texts->erase(
            std::remove(protected_texts->begin(), protected_texts->end(), phrase),
            protected_texts->end());
      }
      continue;
    }

    auto it = std::find_if(current_candidates_.begin(), current_candidates_.end(),
                           [&](const CandItem& c) { return c.text == phrase; });
    if (hit.action == kOverlayActionProtectTop1) {
      float floor_score = (!current_candidates_.empty()) ? current_candidates_.front().score + 1.0f : 10.0f;
      if (it != current_candidates_.end()) {
        CandItem item = std::move(*it);
        current_candidates_.erase(it);
        item.score = std::max(item.score + hit.score_delta * weight_scale, floor_score);
        current_candidates_.insert(current_candidates_.begin(), std::move(item));
      } else if (current_candidates_.size() < FK_MAX_CANDIDATES) {
        current_candidates_.insert(
            current_candidates_.begin(),
            CandItem{phrase, FK_CAND_ZHUYIN_FULL, std::max(10.0f + hit.score_delta * weight_scale, floor_score)});
      }
      if (protected_texts && !isProtected(phrase)) {
        protected_texts->push_back(std::move(phrase));
      }
    } else {
      // kOverlayActionBoostOrAdd
      if (it != current_candidates_.end()) {
        it->score += hit.score_delta * weight_scale;
        if (hit.score_delta > 0.0f && it != current_candidates_.begin() &&
            it->score > current_candidates_.front().score &&
            !(!is_dictpatch && isProtected(current_candidates_.front().text))) {
          CandItem promoted = std::move(*it);
          current_candidates_.erase(it);
          current_candidates_.insert(current_candidates_.begin(), std::move(promoted));
        } else if (hit.score_delta < 0.0f && current_candidates_.size() > 1) {
          // Ensure negative score deltas actually demote penalized candidates.
          const bool keep_slot0 =
              !is_dictpatch && isProtected(current_candidates_.front().text);
          auto sort_begin = keep_slot0
                                ? (current_candidates_.begin() + 1)
                                : current_candidates_.begin();
          std::stable_sort(sort_begin, current_candidates_.end(),
                           [](const CandItem& a, const CandItem& b) { return a.score > b.score; });
        }
      } else if (current_candidates_.size() < FK_MAX_CANDIDATES && hit.score_delta >= 0.0f) {
        float sc = hit.score_delta * weight_scale;
        const bool keep_slot0 =
            !is_dictpatch && !current_candidates_.empty() &&
            isProtected(current_candidates_.front().text);
        size_t ins = (!current_candidates_.empty() &&
                      (keep_slot0 || sc <= current_candidates_.front().score))
                         ? std::min<size_t>(1u, current_candidates_.size())
                         : 0u;
        current_candidates_.insert(current_candidates_.begin() + static_cast<ptrdiff_t>(ins),
                                   CandItem{std::move(phrase), FK_CAND_ZHUYIN_FULL, sc});
      }
    }
  }
}

void KeyboardWanderEngine::applyNumericClassifierBoost(const std::string& reading_key) {
  const NumericContextKind ctx = classifyNumericContext(preceding_tail_);
  if (ctx == NumericContextKind::kNone || current_candidates_.size() < 2) return;

  struct ScoredCand {
    CandItem item;
    int bonus;
    size_t orig_idx;
  };
  bool any_bonus = false;
  std::vector<ScoredCand> ranked;
  ranked.reserve(current_candidates_.size());
  for (size_t i = 0; i < current_candidates_.size(); ++i) {
    int bonus = 0;
    if (current_candidates_[i].source == FK_CAND_ZHUYIN_FULL) {
      bonus = numericClassifierBonus(ctx, reading_key, current_candidates_[i].text);
      if (bonus > 0) any_bonus = true;
    }
    ranked.push_back(ScoredCand{std::move(current_candidates_[i]), bonus, i});
  }
  if (any_bonus) {
    std::stable_sort(ranked.begin(), ranked.end(),
                     [](const ScoredCand& a, const ScoredCand& b) {
                       if (a.bonus != b.bonus) return a.bonus > b.bonus;
                       return a.orig_idx < b.orig_idx;
                     });
  }
  current_candidates_.clear();
  for (auto& r : ranked) {
    current_candidates_.push_back(std::move(r.item));
  }
}

fk_status_t KeyboardWanderEngine::mountPack(const char* pack_id, const fk_asset_ref_t& ref,
                                            int32_t priority, int32_t weight_x100) {
  if (!pack_id || pack_id[0] == '\0') return FK_ERR_INVALID_ARG;
  if (std::strlen(pack_id) > 64u) return FK_ERR_INVALID_ARG;
  std::string id(pack_id);

  auto dict = std::make_unique<OverlayDict>();
  bool ok = false;
  if (ref.fd >= 0) {
    ok = dict->openFromFd(ref.fd, ref.offset, ref.length, kFkDictKindTopicPack);
  } else if (ref.path && ref.path[0] != '\0') {
    ok = dict->openFromPath(ref.path, kFkDictKindTopicPack);
  } else {
    return FK_ERR_INVALID_ARG;
  }
  if (!ok) return FK_ERR_LOAD_FAILED;

  auto existing = std::find_if(mounted_packs_.begin(), mounted_packs_.end(),
                               [&](const MountedOverlayPack& p) { return p.pack_id == id; });
  if (existing != mounted_packs_.end()) {
    existing->dict = std::move(dict);
    existing->priority = priority;
    existing->weight_x100 = (weight_x100 > 0) ? weight_x100 : 100;
  } else {
    if (mounted_packs_.size() >= FK_MAX_MOUNTED_PACKS) return FK_ERR_OOM;
    mounted_packs_.push_back(
        MountedOverlayPack{std::move(id), std::move(dict), priority,
                           (weight_x100 > 0) ? weight_x100 : 100});
  }
  std::sort(mounted_packs_.begin(), mounted_packs_.end(),
            [](const MountedOverlayPack& a, const MountedOverlayPack& b) { return a.priority > b.priority; });
  refreshComposingIfActive();
  return FK_OK;
}

fk_status_t KeyboardWanderEngine::unmountPack(const char* pack_id) {
  if (!pack_id || pack_id[0] == '\0') return FK_ERR_INVALID_ARG;
  std::string id(pack_id);
  auto prev = mounted_packs_.size();
  mounted_packs_.erase(
      std::remove_if(mounted_packs_.begin(), mounted_packs_.end(),
                     [&](const MountedOverlayPack& p) { return p.pack_id == id; }),
      mounted_packs_.end());
  if (mounted_packs_.size() != prev) {
    refreshComposingIfActive();
    return FK_OK;
  }
  return FK_ERR_NOT_READY;
}

fk_status_t KeyboardWanderEngine::applyDictPatch(const fk_asset_ref_t& ref) {
  OverlayDict candidate;
  bool ok = false;
  if (ref.fd >= 0) {
    ok = candidate.openFromFd(ref.fd, ref.offset, ref.length, kFkDictKindDictPatch);
  } else if (ref.path && ref.path[0] != '\0') {
    ok = candidate.openFromPath(ref.path, kFkDictKindDictPatch);
  } else {
    return FK_ERR_INVALID_ARG;
  }
  if (!ok) return FK_ERR_LOAD_FAILED;
  dictpatch_ = std::move(candidate);
  refreshComposingIfActive();
  return FK_OK;
}

void KeyboardWanderEngine::clearDictPatch() {
  dictpatch_.close();
  refreshComposingIfActive();
}

void KeyboardWanderEngine::setStyleProfile(fk_style_profile_t style) {
  if (style == FK_STYLE_CHAT || style == FK_STYLE_FORMAL || style == FK_STYLE_BALANCED) {
    style_profile_ = static_cast<uint32_t>(style);
    refreshComposingIfActive();
  }
}

fk_status_t KeyboardWanderEngine::loadNgramTable(const fk_asset_ref_t& ref) {
  NgramTable candidate;
  bool ok = false;
  if (ref.fd >= 0) {
    ok = candidate.openFromFd(ref.fd, ref.offset, ref.length);
  } else if (ref.path && ref.path[0] != '\0') {
    ok = candidate.openFromPath(ref.path);
  } else {
    return FK_ERR_INVALID_ARG;
  }
  if (!ok) return FK_ERR_LOAD_FAILED;
  ngram_ = std::move(candidate);
  return FK_OK;
}

void KeyboardWanderEngine::clearNgramTable() {
  ngram_.close();
}

bool KeyboardWanderEngine::runBigramLatticeWalk(
    std::string* out_sentence, double* out_score, std::string* out_reading_key,
    bool* out_has_multichar, bool* out_tail_multichar,
    std::vector<std::pair<size_t, std::string>>* out_prefix_by_end) const {
  if (!ngram_.isLoaded() || !grid_ || !out_sentence || !out_score || !out_reading_key) {
    return false;
  }
  const size_t L = grid_->length();
  if (L < 2 || L > 64) return false;

  struct DpState {
    double score;
    int prev_pos;
    int prev_state;
    std::string word;
    std::string reading;
    size_t span_len;
  };

  constexpr size_t kMaxCandsPerSpan = 4u;
  constexpr size_t kMaxStatesPerPos = 8u;
  std::vector<std::vector<DpState>> dp(L + 1u);
  dp[0].push_back(DpState{0.0, -1, -1, armor_mode_ ? "" : preceding_prev1_, "", 0u});

  const auto& spans = grid_->spans();
  for (size_t pos = 0; pos < L; ++pos) {
    if (dp[pos].empty()) continue;
    const auto& span = spans[pos];
    for (size_t slen = 1u; slen <= span.maxLength() && pos + slen <= L; ++slen) {
      const auto& node = span.nodeOf(slen);
      if (!node) continue;
      size_t taken = 0;
      for (const auto& u : node->unigrams()) {
        const std::string& val = u.value();
        if (val.empty() || isRawBopomofoGlyph(val) || val.rfind("MACRO@", 0) == 0) continue;
        // Preserve PROTECT_TOP1 spans against NgramTable bigram deltas (which can reach +-6.0).
        const double prot_bonus =
            (composite_lm_ && composite_lm_->isOverlayProtected(node->reading(), val)) ? 20.0 : 0.0;
        double best_sc = -1e18;
        int best_prev = -1;
        for (size_t pi = 0; pi < dp[pos].size(); ++pi) {
          const auto& prev = dp[pos][pi];
          double bi = 0.0;
          if (!prev.word.empty()) {
            bi = static_cast<double>(ngram_.scoreEdge(prev.word, val, style_profile_));
          }
          double cand_sc = prev.score + u.score() + prot_bonus + bi;
          if (cand_sc > best_sc) {
            best_sc = cand_sc;
            best_prev = static_cast<int>(pi);
          }
        }
        if (best_prev >= 0) {
          dp[pos + slen].push_back(DpState{best_sc, static_cast<int>(pos), best_prev,
                                           val, node->reading(), slen});
        }
        if (++taken >= kMaxCandsPerSpan) break;
      }
    }
    if (dp[pos + 1u].size() > kMaxStatesPerPos) {
      std::sort(dp[pos + 1u].begin(), dp[pos + 1u].end(),
                [](const DpState& a, const DpState& b) { return a.score > b.score; });
      dp[pos + 1u].resize(kMaxStatesPerPos);
    }
  }

  if (dp[L].empty()) return false;
  size_t best_end = 0;
  for (size_t i = 1; i < dp[L].size(); ++i) {
    if (dp[L][i].score > dp[L][best_end].score) best_end = i;
  }

  std::vector<const DpState*> chain;
  int cur_pos = static_cast<int>(L);
  int cur_st = static_cast<int>(best_end);
  while (cur_pos > 0 && cur_st >= 0) {
    const DpState& st = dp[static_cast<size_t>(cur_pos)][static_cast<size_t>(cur_st)];
    chain.push_back(&st);
    cur_pos = st.prev_pos;
    cur_st = st.prev_state;
  }
  if (chain.empty()) return false;
  std::reverse(chain.begin(), chain.end());

  out_sentence->clear();
  out_reading_key->clear();
  if (out_prefix_by_end) {
    out_prefix_by_end->clear();
    out_prefix_by_end->emplace_back(0u, "");
  }
  *out_score = dp[L][best_end].score;
  bool any_multi = false;
  size_t pos_acc = 0u;
  for (const auto* st : chain) {
    out_sentence->append(st->word);
    pos_acc += st->span_len;
    if (out_prefix_by_end) {
      out_prefix_by_end->emplace_back(pos_acc, *out_sentence);
    }
    if (!st->reading.empty()) {
      if (!out_reading_key->empty()) out_reading_key->push_back('-');
      out_reading_key->append(st->reading);
    }
    if (st->span_len >= 2u) any_multi = true;
  }
  if (out_has_multichar) *out_has_multichar = any_multi;
  if (out_tail_multichar) *out_tail_multichar = (chain.back()->span_len >= 2u);
  return !out_sentence->empty();
}

fk_status_t KeyboardWanderEngine::getNBest(uint32_t max_n, fk_nbest_entry_t* out_entries,
                                           uint32_t* out_count) const {
  if (!out_entries || !out_count || max_n == 0u) return FK_ERR_INVALID_ARG;
  uint32_t n = static_cast<uint32_t>(
      std::min<size_t>(static_cast<size_t>(max_n), current_candidates_.size()));
  for (uint32_t i = 0; i < n; ++i) {
    out_entries[i].text = current_candidates_[i].text.c_str();
    out_entries[i].text_len = static_cast<uint32_t>(current_candidates_[i].text.size());
    out_entries[i].score = current_candidates_[i].score;
  }
  *out_count = n;
  return FK_OK;
}

void KeyboardWanderEngine::getMetrics(fk_metrics_t* out) const {
  if (!out || out->struct_size != sizeof(fk_metrics_t)) return;
  out->abi_version = FK_ABI_VERSION;
  out->cold_start_us = cold_start_us_;
  out->total_keystrokes = total_keystrokes_;

  if (latency_count_ > 0) {
    std::vector<uint64_t> sorted(latency_ring_, latency_ring_ + latency_count_);
    std::sort(sorted.begin(), sorted.end());
    auto pct = [&](double p) -> uint64_t {
      size_t idx = static_cast<size_t>(std::ceil(p * static_cast<double>(sorted.size()))) - 1;
      if (idx >= sorted.size()) idx = sorted.size() - 1;
      return sorted[idx];
    };
    out->decode_p50_us = pct(0.50);
    out->decode_p95_us = pct(0.95);
    out->decode_p99_us = pct(0.99);
  } else {
    out->decode_p50_us = 0;
    out->decode_p95_us = 0;
    out->decode_p99_us = 0;
  }

  uint64_t overlay_bytes = dictpatch_.mappedBytes() + ngram_.mappedBytes();
  for (const auto& p : mounted_packs_) {
    if (p.dict) overlay_bytes += p.dict->mappedBytes();
  }
  out->mapped_dict_bytes = mcb_mapped_.length() + assoc_mapped_.length() +
                           shorthand_.mappedBytes() + symspell_.mappedBytes() +
                           pinyin_.mappedBytes() + overlay_bytes;
  out->arena_capacity_bytes = arena_.capacity();
  out->arena_peak_bytes = arena_.peak();
  out->opencc_loaded = opencc_.isLoaded() ? 1u : 0u;
  out->armor_active = (user_db_ && user_db_->isLearningFrozen()) ? 1u : 0u;
  out->user_db_mode = user_db_ ? static_cast<uint32_t>(user_db_->mode()) : 0u;
  out->error_count = error_count_;
  out->active_packs_count = static_cast<uint32_t>(mounted_packs_.size());
  out->dictpatch_loaded = dictpatch_.isLoaded() ? 1u : 0u;
  out->style_profile = style_profile_;
  out->ngram_loaded = ngram_.isLoaded() ? 1u : 0u;
  out->ngram_hit_rate_permille = ngram_.hitRatePermille();
}

}  // namespace keyboard_wander
