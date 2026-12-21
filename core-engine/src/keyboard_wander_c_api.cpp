#include "keyboard_wander_core.h"

#include <exception>
#include <new>

#include "keyboard_wander_engine.hpp"

struct fk_engine {
  keyboard_wander::KeyboardWanderEngine impl;
};

extern "C" {

uint32_t fk_abi_version(void) { return FK_ABI_VERSION; }

fk_status_t fk_engine_create(const fk_config_t* config, fk_engine_t** out_engine) {
  if (!config || !out_engine) return FK_ERR_INVALID_ARG;
  *out_engine = nullptr;

  try {
    fk_engine_t* handle = new fk_engine();
    fk_status_t st = handle->impl.init(*config);
    if (st != FK_OK) {
      delete handle;
      return st;
    }
    *out_engine = handle;
    return FK_OK;
  } catch (const std::bad_alloc&) {
    return FK_ERR_OOM;
  } catch (...) {
    return FK_ERR_LOAD_FAILED;
  }
}

void fk_engine_destroy(fk_engine_t* engine) {
  try {
    delete engine;
  } catch (...) {
  }
}

fk_status_t fk_engine_process_key(fk_engine_t* engine, const fk_key_event_t* event,
                                  fk_response_t* out_resp) {
  if (!engine || !event || !out_resp) return FK_ERR_INVALID_ARG;
  try {
    return engine->impl.processKey(*event, out_resp);
  } catch (const std::bad_alloc&) {
    return FK_ERR_OOM;
  } catch (...) {
    return FK_ERR_LOAD_FAILED;
  }
}

void fk_engine_reset(fk_engine_t* engine) {
  if (!engine) return;
  try {
    engine->impl.reset();
  } catch (...) {
  }
}

void fk_engine_set_armor_mode(fk_engine_t* engine, int enabled) {
  if (!engine) return;
  try {
    engine->impl.setArmorMode(enabled != 0);
  } catch (...) {
  }
}

fk_status_t fk_engine_set_opencc_mode(fk_engine_t* engine, fk_opencc_mode_t mode) {
  if (!engine) return FK_ERR_INVALID_ARG;
  try {
    return engine->impl.setOpenCcMode(mode);
  } catch (const std::bad_alloc&) {
    return FK_ERR_OOM;
  } catch (...) {
    return FK_ERR_LOAD_FAILED;
  }
}

int32_t fk_engine_convert_text(fk_engine_t* engine, fk_opencc_mode_t mode, const char* utf8_in,
                               size_t in_len, char* utf8_out, size_t out_capacity) {
  if (!engine) return FK_ERR_INVALID_ARG;
  try {
    return engine->impl.convertText(mode, utf8_in, in_len, utf8_out, out_capacity);
  } catch (const std::bad_alloc&) {
    return FK_ERR_OOM;
  } catch (...) {
    return FK_ERR_LOAD_FAILED;
  }
}

fk_status_t fk_engine_attach_user_db(fk_engine_t* engine, const char* base_path,
                                     const char* delta_path, int read_only) {
  if (!engine) return FK_ERR_INVALID_ARG;
  try {
    return engine->impl.attachUserDb(base_path, delta_path, read_only != 0);
  } catch (const std::bad_alloc&) {
    return FK_ERR_OOM;
  } catch (...) {
    return FK_ERR_LOAD_FAILED;
  }
}

void fk_engine_detach_user_db(fk_engine_t* engine) {
  if (!engine) return;
  try {
    engine->impl.detachUserDb();
  } catch (...) {
  }
}

void fk_engine_set_user_db_mode(fk_engine_t* engine, uint32_t mode) {
  if (!engine) return;
  try {
    engine->impl.setUserDbMode(mode);
  } catch (...) {
  }
}

fk_status_t fk_engine_import_user_boost(fk_engine_t* engine, const char* ns, const char* key,
                                        const char* phrase, uint32_t count) {
  if (!engine) return FK_ERR_INVALID_ARG;
  try {
    return engine->impl.importUserBoost(ns, key, phrase, count);
  } catch (const std::bad_alloc&) {
    return FK_ERR_OOM;
  } catch (...) {
    return FK_ERR_LOAD_FAILED;
  }
}

fk_status_t fk_engine_remove_user_boost(fk_engine_t* engine, const char* ns, const char* key,
                                        const char* phrase) {
  if (!engine || !ns || !key || !phrase) return FK_ERR_INVALID_ARG;
  try {
    return engine->impl.removeUserBoost(ns, key, phrase);
  } catch (...) {
    return FK_ERR_LOAD_FAILED;
  }
}

void fk_engine_clear_user_boosts(fk_engine_t* engine) {
  if (!engine) return;
  try {
    engine->impl.clearUserBoosts();
  } catch (...) {
  }
}

fk_status_t fk_engine_set_user_phrases(fk_engine_t* engine, const char* utf8_lines, size_t len) {
  if (!engine) return FK_ERR_INVALID_ARG;
  if (len > 0u && !utf8_lines) return FK_ERR_INVALID_ARG;
  try {
    return engine->impl.setUserPhrases(utf8_lines, len);
  } catch (const std::bad_alloc&) {
    return FK_ERR_OOM;
  } catch (...) {
    return FK_ERR_LOAD_FAILED;
  }
}

void fk_engine_clear_user_phrases(fk_engine_t* engine) {
  if (!engine) return;
  try {
    engine->impl.clearUserPhrases();
  } catch (...) {
  }
}

int32_t fk_engine_pop_learned_event(fk_engine_t* engine, char* utf8_out, size_t out_capacity) {
  if (!engine) return FK_ERR_INVALID_ARG;
  try {
    return engine->impl.popLearnedEvent(utf8_out, out_capacity);
  } catch (const std::bad_alloc&) {
    return FK_ERR_OOM;
  } catch (...) {
    return FK_ERR_LOAD_FAILED;
  }
}

void fk_engine_trim_memory(fk_engine_t* engine, int level) {
  if (!engine) return;
  try {
    engine->impl.trimMemory(level);
  } catch (...) {
  }
}

fk_status_t fk_engine_predict_next(fk_engine_t* engine, const char* preceding_utf8, size_t in_len,
                                   fk_response_t* out_resp) {
  if (!engine || !out_resp) return FK_ERR_INVALID_ARG;
  try {
    return engine->impl.predictNext(preceding_utf8, in_len, out_resp);
  } catch (const std::bad_alloc&) {
    return FK_ERR_OOM;
  } catch (...) {
    return FK_ERR_LOAD_FAILED;
  }
}

void fk_engine_set_preceding_context(fk_engine_t* engine, const char* preceding_utf8,
                                     size_t in_len) {
  if (!engine) return;
  try {
    engine->impl.setPrecedingContext(preceding_utf8, in_len);
  } catch (...) {
  }
}

int32_t fk_engine_lookup_reading(fk_engine_t* engine, const char* utf8_char, size_t in_len,
                                 char* utf8_out, size_t out_capacity) {
  if (!engine) return FK_ERR_INVALID_ARG;
  try {
    return engine->impl.lookupReading(utf8_char, in_len, utf8_out, out_capacity);
  } catch (const std::bad_alloc&) {
    return FK_ERR_OOM;
  } catch (...) {
    return FK_ERR_LOAD_FAILED;
  }
}

fk_status_t fk_engine_load_pinyin_dict(fk_engine_t* engine, const fk_asset_ref_t* pinyin_dict) {
  if (!engine || !pinyin_dict) return FK_ERR_INVALID_ARG;
  try {
    return engine->impl.loadPinyinDict(*pinyin_dict);
  } catch (const std::bad_alloc&) {
    return FK_ERR_OOM;
  } catch (...) {
    return FK_ERR_LOAD_FAILED;
  }
}

void fk_engine_set_pinyin_config(fk_engine_t* engine, uint32_t scheme, uint32_t fuzzy_mask) {
  if (!engine) return;
  try {
    engine->impl.setPinyinConfig(scheme, fuzzy_mask);
  } catch (...) {
  }
}

void fk_engine_set_zhuyin_layout(fk_engine_t* engine, uint32_t layout) {
  if (!engine) return;
  try {
    engine->impl.setZhuyinLayout(layout);
  } catch (...) {
  }
}

fk_status_t fk_engine_decode_glide(fk_engine_t* engine, const float* xs, const float* ys,
                                   size_t point_count, uint32_t sensitivity, uint32_t flags,
                                   fk_response_t* out_resp) {
  if (!engine || !xs || !ys || !out_resp) return FK_ERR_INVALID_ARG;
  try {
    return engine->impl.decodeGlide(xs, ys, point_count, sensitivity, flags, out_resp);
  } catch (const std::bad_alloc&) {
    return FK_ERR_OOM;
  } catch (...) {
    return FK_ERR_LOAD_FAILED;
  }
}

fk_status_t fk_engine_decode_zhuyin_glide(fk_engine_t* engine, const float* xs, const float* ys,
                                          size_t point_count, uint32_t sensitivity, uint32_t flags,
                                          fk_response_t* out_resp) {
  if (!engine || !xs || !ys || !out_resp) return FK_ERR_INVALID_ARG;
  try {
    return engine->impl.decodeZhuyinGlide(xs, ys, point_count, sensitivity, flags, out_resp);
  } catch (const std::bad_alloc&) {
    return FK_ERR_OOM;
  } catch (...) {
    return FK_ERR_LOAD_FAILED;
  }
}

int32_t fk_engine_lookup_pinyin(fk_engine_t* engine, const char* utf8_char, size_t in_len,
                                char* utf8_out, size_t out_capacity) {
  if (!engine) return FK_ERR_INVALID_ARG;
  try {
    return engine->impl.lookupPinyin(utf8_char, in_len, utf8_out, out_capacity);
  } catch (const std::bad_alloc&) {
    return FK_ERR_OOM;
  } catch (...) {
    return FK_ERR_LOAD_FAILED;
  }
}

fk_status_t fk_engine_get_metrics(const fk_engine_t* engine, fk_metrics_t* out_metrics) {
  if (!engine || !out_metrics || out_metrics->struct_size != sizeof(fk_metrics_t)) {
    return FK_ERR_INVALID_ARG;
  }
  try {
    engine->impl.getMetrics(out_metrics);
    return FK_OK;
  } catch (...) {
    return FK_ERR_LOAD_FAILED;
  }
}

fk_status_t fk_engine_mount_pack(fk_engine_t* engine, const char* pack_id,
                                 const fk_asset_ref_t* pack_ref, int32_t priority,
                                 int32_t weight_x100) {
  if (!engine || !pack_id || !pack_ref) return FK_ERR_INVALID_ARG;
  try {
    return engine->impl.mountPack(pack_id, *pack_ref, priority, weight_x100);
  } catch (const std::bad_alloc&) {
    return FK_ERR_OOM;
  } catch (...) {
    return FK_ERR_LOAD_FAILED;
  }
}

fk_status_t fk_engine_unmount_pack(fk_engine_t* engine, const char* pack_id) {
  if (!engine || !pack_id) return FK_ERR_INVALID_ARG;
  try {
    return engine->impl.unmountPack(pack_id);
  } catch (...) {
    return FK_ERR_LOAD_FAILED;
  }
}

fk_status_t fk_engine_apply_dictpatch(fk_engine_t* engine, const fk_asset_ref_t* patch_ref) {
  if (!engine || !patch_ref) return FK_ERR_INVALID_ARG;
  try {
    return engine->impl.applyDictPatch(*patch_ref);
  } catch (const std::bad_alloc&) {
    return FK_ERR_OOM;
  } catch (...) {
    return FK_ERR_LOAD_FAILED;
  }
}

void fk_engine_clear_dictpatch(fk_engine_t* engine) {
  if (!engine) return;
  try {
    engine->impl.clearDictPatch();
  } catch (...) {
  }
}

void fk_engine_set_style_profile(fk_engine_t* engine, fk_style_profile_t style) {
  if (!engine) return;
  try {
    engine->impl.setStyleProfile(style);
  } catch (...) {
  }
}

fk_status_t fk_engine_load_ngram_table(fk_engine_t* engine, const fk_asset_ref_t* ngram_ref) {
  if (!engine || !ngram_ref) return FK_ERR_INVALID_ARG;
  try {
    return engine->impl.loadNgramTable(*ngram_ref);
  } catch (const std::bad_alloc&) {
    return FK_ERR_OOM;
  } catch (...) {
    return FK_ERR_LOAD_FAILED;
  }
}

void fk_engine_clear_ngram_table(fk_engine_t* engine) {
  if (!engine) return;
  try {
    engine->impl.clearNgramTable();
  } catch (...) {
  }
}

fk_status_t fk_engine_get_nbest(const fk_engine_t* engine, uint32_t max_n,
                                fk_nbest_entry_t* out_entries, uint32_t* out_count) {
  if (!engine || !out_entries || !out_count) return FK_ERR_INVALID_ARG;
  try {
    return engine->impl.getNBest(max_n, out_entries, out_count);
  } catch (...) {
    return FK_ERR_LOAD_FAILED;
  }
}

}  // extern "C"
