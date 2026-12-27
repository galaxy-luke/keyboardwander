#ifndef KEYBOARD_WANDER_ENGINE_HPP_
#define KEYBOARD_WANDER_ENGINE_HPP_

#include <cstdint>
#include <memory>
#include <string>
#include <unordered_map>
#include <vector>

#include "Mandarin.h"
#include "McBopomofoLM.h"
#include "composite_lm.hpp"
#include "keyboard_wander_core.h"
#include "gramambular2/reading_grid.h"
#include "mapped_file.hpp"
#include "ngram_table.hpp"
#include "numeric_classifier.hpp"
#include "opencc_bridge.hpp"
#include "overlay_dict.hpp"
#include "pinyin_engine.hpp"
#include "scratch_arena.hpp"
#include "shorthand_engine.hpp"
#include "symspell_engine.hpp"
#include "user_db.hpp"

namespace keyboard_wander {

class KeyboardWanderEngine {
 public:
  KeyboardWanderEngine();
  ~KeyboardWanderEngine();

  fk_status_t init(const fk_config_t& config);
  fk_status_t processKey(const fk_key_event_t& ev, fk_response_t* out_resp);
  fk_status_t predictNext(const char* preceding_utf8, size_t in_len, fk_response_t* out_resp);
  void setPrecedingContext(const char* preceding_utf8, size_t in_len);
  void reset();
  void setArmorMode(bool enabled);
  fk_status_t setOpenCcMode(fk_opencc_mode_t mode);
  int32_t convertText(fk_opencc_mode_t mode, const char* utf8_in, size_t in_len,
                      char* utf8_out, size_t out_capacity);
  fk_status_t attachUserDb(const char* base_path, const char* delta_path, bool read_only);
  void detachUserDb();
  void setUserDbMode(uint32_t mode);
  fk_status_t importUserBoost(const char* ns, const char* key, const char* phrase, uint32_t count);
  fk_status_t removeUserBoost(const char* ns, const char* key, const char* phrase);
  void clearUserBoosts();
  fk_status_t setUserPhrases(const char* utf8_lines, size_t len);
  void clearUserPhrases();
  int32_t popLearnedEvent(char* utf8_out, size_t out_capacity);
  void trimMemory(int level);
  int32_t lookupReading(const char* utf8_char, size_t in_len, char* utf8_out, size_t out_capacity);
  fk_status_t loadPinyinDict(const fk_asset_ref_t& ref);
  void setPinyinConfig(uint32_t scheme, uint32_t fuzzy_mask);
  void setZhuyinLayout(uint32_t layout);
  fk_status_t decodeGlide(const float* xs, const float* ys, size_t point_count,
                          uint32_t sensitivity, uint32_t flags, fk_response_t* out_resp);
  fk_status_t decodeZhuyinGlide(const float* xs, const float* ys, size_t point_count,
                                uint32_t sensitivity, uint32_t flags, fk_response_t* out_resp);
  int32_t lookupPinyin(const char* utf8_char, size_t in_len, char* utf8_out, size_t out_capacity);
  fk_status_t mountPack(const char* pack_id, const fk_asset_ref_t& ref,
                        int32_t priority, int32_t weight_x100);
  fk_status_t unmountPack(const char* pack_id);
  fk_status_t applyDictPatch(const fk_asset_ref_t& ref);
  void clearDictPatch();
  void setStyleProfile(fk_style_profile_t style);
  fk_status_t loadNgramTable(const fk_asset_ref_t& ref);
  void clearNgramTable();
  fk_status_t getNBest(uint32_t max_n, fk_nbest_entry_t* out_entries, uint32_t* out_count) const;
  void getMetrics(fk_metrics_t* out) const;

 private:
  struct CandItem {
    std::string text;
    uint32_t source;
    float score;
    uint16_t span_start = 0;
    uint16_t span_end = 0;
    uint8_t is_full_sentence = 1;
    std::string node_reading = {};  // Non-empty for ReadingGrid local segment overrides
  };

  struct KeyRecord {
    uint32_t event_type;
    uint32_t keycode;
    uint32_t flags;
    float norm_x = 0.0f;
    float norm_y = 0.0f;
    uint8_t has_coords = 0u;
  };

  struct SegmentOverride {
    size_t loc;
    std::string reading;
    std::string value;
  };

  struct WalkSegment {
    size_t start = 0;
    size_t len = 0;
    std::string value;
  };

  struct TrackRResult {
    bool valid = false;
    bool has_consonant_reversal = false;
    bool has_medial_vowel_then_consonant = false;
    std::string top_sentence;
    double total_score = -1e9;
    size_t syllable_count = 0;
    std::string reading_display;
    std::vector<std::string> alt_candidates;
  };

  bool openAsset(const fk_asset_ref_t& ref, ReadOnlyMappedFile* out);
  void clearComposingState();
  void replayBuffer();
  void refreshComposingIfActive();
  void applySingleCharToState(char ch, uint32_t flags);
  void rebuildCandidates();
  void populateResponse(fk_response_t* out_resp, const std::string& committed, uint32_t consumed);
  TrackRResult evaluateTrackR() const;
  bool tryDeadEndNeighborRepair(bool triggered_by_space, size_t* out_key_idx,
                                char* out_replacement_ch, std::string* out_repaired_reading) const;
  bool evaluateContextualNeighborRepair(double base_score, const std::string& base_sentence,
                                        std::string* out_sentence, double* out_score) const;
  void evaluateHalfTonedRescue(double base_score, bool base_has_multichar,
                               const std::string& base_sentence,
                               std::vector<CandItem>* out_cands) const;
  bool buildContextualChainCandidate(const std::vector<std::string>& readings,
                                     const std::vector<WalkSegment>& segments,
                                     std::string* out_sentence,
                                     bool* out_promote_top1);
  std::string toTraditionalIfSimplifiedMode(const std::string& s);
  void applySavedOverridesToGrid();
  void recordCommitLearning(const std::string& committed, const std::string& first_sym_hint,
                            bool skip_global_zh = false);
  std::string extractFirstBopomofoSymbolFromCommitted(const std::string& committed);
  void recordLatencyUs(uint64_t us);
  std::string maybeConvertOutput(const std::string& text);
  std::string rawToBopomofoFallback(const std::string& raw) const;
  static uint32_t utf8ToUtf16Len(const std::string& s);

  struct CharReadingEntry {
    uint32_t codepoint;
    uint32_t reading_off;
    uint16_t reading_len;
  };

  struct ZhuyinSyllableEntry {
    Formosa::Mandarin::BPMF bpmf;
    float best_score;
    bool has_tone_key;
  };
  void ensureZhuyinSyllableIndex();
  void lookupAssocSuffixesFast(const std::string& row_key_prefix,
                               const std::string& full_value_prefix,
                               const std::string& first_sym_filter,
                               size_t required_reading_index,
                               size_t max_results,
                               std::vector<std::string>* out) const;

  // Mapped read-only dictionaries & overlays (0 KB private dirty RAM).
  // Declared BEFORE base_lm_/composite_lm_/grid_ so RAII teardown destroys grid_ & composite_lm_
  // before the backing mmap buffers and overlay containers.
  ReadOnlyMappedFile mcb_mapped_;
  ReadOnlyMappedFile assoc_mapped_;
  std::vector<MountedOverlayPack> mounted_packs_;
  OverlayDict dictpatch_;
  NgramTable ngram_;
  uint32_t style_profile_ = FK_STYLE_BALANCED;
  std::shared_ptr<McBopomofo::McBopomofoLM> base_lm_;
  std::shared_ptr<CompositeLanguageModel> composite_lm_;
  std::shared_ptr<Formosa::Gramambular2::LanguageModel> lm_;
  std::unique_ptr<Formosa::Gramambular2::ReadingGrid> grid_;
  Formosa::Mandarin::BopomofoReadingBuffer reading_buf_;
  Formosa::Mandarin::BopomofoReadingBuffer toneless_buf_;

  ShorthandEngine shorthand_;
  SymSpellMmapEngine symspell_;
  PinyinEngine pinyin_;
  OpenCcBridge opencc_;
  uint32_t pinyin_scheme_ = FK_PINYIN_FULL;
  uint32_t pinyin_fuzzy_mask_ = FK_FUZZY_NONE;
  uint32_t zhuyin_layout_ = FK_ZHUYIN_STANDARD;
  std::unique_ptr<IUserDb> user_db_;
  ScratchArena arena_;
  // Flat sorted lookup table (~370 KB single allocation vs ~4 MB dual unordered_map)
  std::vector<CharReadingEntry> char_readings_;
  bool reading_index_built_ = false;
  std::vector<ZhuyinSyllableEntry> zhuyin_syllables_;
  bool zhuyin_syllable_index_built_ = false;
  bool armor_mode_ = false;
  bool db_read_only_ = false;

  // Active composing state
  std::vector<KeyRecord> key_history_;
  std::string raw_ascii_;
  std::vector<uint8_t> shorthand_syms_;
  std::vector<uint8_t> toneless_initials_;
  std::vector<std::string> toneless_syllables_;
  bool english_mode_active_ = false;
  bool pinyin_mode_active_ = false;
  std::string pinyin_segmented_preview_;
  bool no_mixed_english_ = false;
  bool no_auto_correct_ = false;
  bool no_toneless_shorthand_ = false;
  bool no_order_tolerance_ = false;
  bool no_segment_edit_ = false;
  bool no_first_symbol_assoc_ = false;
  uint32_t neighbor_repair_level_ = FK_ZHUYIN_REPAIR_OFF;
  bool invalid_syllable_alert_ = false;
  bool neighbor_repaired_ = false;
  bool replaying_buffer_ = false;
  std::vector<size_t> cur_syl_key_indices_;
  std::vector<std::vector<size_t>> grid_syl_key_indices_;
  bool any_tone_typed_ = false;
  bool shorthand_eligible_ = true;
  bool track_a_broken_ = false;
  bool toneless_broken_ = false;
  bool any_reverse_seen_ = false;
  bool segment_cursor_active_ = false;
  size_t edit_cursor_ = 0;
  std::vector<SegmentOverride> segment_overrides_;
  bool track_r_won_top1_ = false;
  bool strong_toneless_suppressed_track_r_ = false;
  std::string track_r_reading_display_;
  std::string first_bopomofo_sym_;
  std::string active_walk_sentence_;
  uint16_t active_seg_utf16_start_ = 0;
  uint16_t active_seg_utf16_end_ = 0;
  std::string preceding_prev2_;
  std::string preceding_prev1_;
  std::string preceding_tail_;
  std::string active_reading_key_;
  std::vector<CandItem> current_candidates_;

  void applyOverlayDict(const OverlayDict& dict, const std::string& reading_key,
                        float weight_scale, bool is_dictpatch,
                        std::vector<std::string>* protected_texts);
  void applyNumericClassifierBoost(const std::string& reading_key);
  bool runBigramLatticeWalk(std::string* out_sentence, double* out_score,
                            std::string* out_reading_key,
                            bool* out_has_multichar, bool* out_tail_multichar,
                            std::vector<std::pair<size_t, std::string>>* out_prefix_by_end = nullptr) const;

  // Telemetry (pure numeric, zero PII)
  uint64_t cold_start_us_ = 0;
  uint64_t total_keystrokes_ = 0;
  uint32_t error_count_ = 0;
  static constexpr size_t kLatencyWindow = 1024;
  uint64_t latency_ring_[kLatencyWindow] = {};
  size_t latency_count_ = 0;
  size_t latency_cursor_ = 0;
};

}  // namespace keyboard_wander

#endif  // KEYBOARD_WANDER_ENGINE_HPP_
