#include <jni.h>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

#include "keyboard_wander_core.h"

namespace {

// Standard UTF-8 -> UTF-16 (jchar) converter so 4-byte supplementary codepoints
// (Emoji like 🇹🇼/💻/📱/😀 and CJK Ext-B Hanzi like 𠮷) NEVER hit JNI Modified-UTF-8 SIGABRT!
jstring utf8ToJString(JNIEnv* env, const char* s, size_t len) {
  if (!s || len == 0) {
    static const jchar kEmpty = 0;
    return env->NewString(&kEmpty, 0);
  }
  std::vector<jchar> out;
  out.reserve(len);
  const auto* p = reinterpret_cast<const uint8_t*>(s);
  size_t i = 0;
  while (i < len) {
    uint32_t cp = 0xFFFDu;
    uint8_t b0 = p[i];
    if (b0 < 0x80u) {
      cp = b0;
      i += 1;
    } else if ((b0 & 0xE0u) == 0xC0u && i + 1 < len && (p[i + 1] & 0xC0u) == 0x80u) {
      cp = ((b0 & 0x1Fu) << 6) | (p[i + 1] & 0x3Fu);
      if (cp < 0x80u) cp = 0xFFFDu;
      i += 2;
    } else if ((b0 & 0xF0u) == 0xE0u && i + 2 < len && (p[i + 1] & 0xC0u) == 0x80u &&
               (p[i + 2] & 0xC0u) == 0x80u) {
      cp = ((b0 & 0x0Fu) << 12) | ((p[i + 1] & 0x3Fu) << 6) | (p[i + 2] & 0x3Fu);
      if (cp < 0x800u || (cp >= 0xD800u && cp <= 0xDFFFu)) cp = 0xFFFDu;
      i += 3;
    } else if ((b0 & 0xF8u) == 0xF0u && i + 3 < len && (p[i + 1] & 0xC0u) == 0x80u &&
               (p[i + 2] & 0xC0u) == 0x80u && (p[i + 3] & 0xC0u) == 0x80u) {
      cp = ((b0 & 0x07u) << 18) | ((p[i + 1] & 0x3Fu) << 12) | ((p[i + 2] & 0x3Fu) << 6) |
           (p[i + 3] & 0x3Fu);
      if (cp < 0x10000u || cp > 0x10FFFFu) cp = 0xFFFDu;
      i += 4;
    } else {
      i += 1;
    }

    if (cp <= 0xFFFFu) {
      out.push_back(static_cast<jchar>(cp));
    } else {
      cp -= 0x10000u;
      out.push_back(static_cast<jchar>(0xD800u + (cp >> 10)));
      out.push_back(static_cast<jchar>(0xDC00u + (cp & 0x3FFu)));
    }
  }
  return env->NewString(out.data(), static_cast<jsize>(out.size()));
}

// Standard UTF-16 (jstring) -> UTF-8 converter (handles supplementary surrogate pairs cleanly
// instead of JNI GetStringUTFChars's 6-byte CESU-8 encoding).
std::string jStringToUtf8(JNIEnv* env, jstring jstr) {
  if (!jstr) return {};
  jsize len = env->GetStringLength(jstr);
  if (len <= 0) return {};
  const jchar* chars = env->GetStringChars(jstr, nullptr);
  if (!chars) return {};

  std::string out;
  out.reserve(static_cast<size_t>(len) * 3u);
  for (jsize i = 0; i < len; ++i) {
    uint32_t cp = chars[i];
    if (cp >= 0xD800u && cp <= 0xDBFFu) {
      if (i + 1 < len && chars[i + 1] >= 0xDC00u && chars[i + 1] <= 0xDFFFu) {
        uint32_t low = chars[++i];
        cp = 0x10000u + (((cp - 0xD800u) << 10) | (low - 0xDC00u));
      } else {
        cp = 0xFFFDu;
      }
    } else if (cp >= 0xDC00u && cp <= 0xDFFFu) {
      cp = 0xFFFDu;
    }

    if (cp < 0x80u) {
      out.push_back(static_cast<char>(cp));
    } else if (cp < 0x800u) {
      out.push_back(static_cast<char>(0xC0u | (cp >> 6)));
      out.push_back(static_cast<char>(0x80u | (cp & 0x3Fu)));
    } else if (cp < 0x10000u) {
      out.push_back(static_cast<char>(0xE0u | (cp >> 12)));
      out.push_back(static_cast<char>(0x80u | ((cp >> 6) & 0x3Fu)));
      out.push_back(static_cast<char>(0x80u | (cp & 0x3Fu)));
    } else {
      out.push_back(static_cast<char>(0xF0u | (cp >> 18)));
      out.push_back(static_cast<char>(0x80u | ((cp >> 12) & 0x3Fu)));
      out.push_back(static_cast<char>(0x80u | ((cp >> 6) & 0x3Fu)));
      out.push_back(static_cast<char>(0x80u | (cp & 0x3Fu)));
    }
  }
  env->ReleaseStringChars(jstr, chars);
  return out;
}

bool jStringToUtf8NoNul(JNIEnv* env, jstring jstr, std::string& out) {
  if (!jstr) return false;
  out = jStringToUtf8(env, jstr);
  return out.find('\0') == std::string::npos;
}

bool setStringElement(JNIEnv* env, jobjectArray arr, jsize idx, const char* s, size_t len) {
  jstring js = utf8ToJString(env, s, len);
  if (!js || env->ExceptionCheck()) {
    if (js) env->DeleteLocalRef(js);
    return false;
  }
  env->SetObjectArrayElement(arr, idx, js);
  env->DeleteLocalRef(js);
  return !env->ExceptionCheck();
}

jobjectArray packResponseToStringArray(JNIEnv* env, const fk_response_t& resp) {
  jclass strClass = env->FindClass("java/lang/String");
  if (!strClass || env->ExceptionCheck()) return nullptr;
  jsize total = static_cast<jsize>(6u + resp.candidate_count);
  jobjectArray arr = env->NewObjectArray(total, strClass, nullptr);
  env->DeleteLocalRef(strClass);
  if (!arr || env->ExceptionCheck()) return nullptr;

  if (!setStringElement(env, arr, 0, resp.committed_text, resp.committed_len)) return nullptr;
  if (!setStringElement(env, arr, 1, resp.composing_text, resp.composing_len)) return nullptr;

  char meta[144];
  int metaLen = std::snprintf(
      meta, sizeof(meta), "%u,%u,%u,%u,%u,%u,%u,%u,%u,%u",
      resp.cursor_utf16,
      resp.consumed,
      resp.armor_active,
      static_cast<unsigned>(resp.syllable_count),
      static_cast<unsigned>(resp.active_syllable_cursor),
      static_cast<unsigned>(resp.active_segment_utf16_start),
      static_cast<unsigned>(resp.active_segment_utf16_end),
      static_cast<unsigned>(resp.segment_edit_active),
      static_cast<unsigned>(resp.invalid_syllable_alert),
      static_cast<unsigned>(resp.neighbor_repaired));
  if (metaLen < 0) metaLen = 0;
  size_t safeMetaLen = (static_cast<size_t>(metaLen) < sizeof(meta))
                           ? static_cast<size_t>(metaLen)
                           : (sizeof(meta) - 1u);
  if (!setStringElement(env, arr, 2, meta, safeMetaLen)) return nullptr;
  if (!setStringElement(env, arr, 3, resp.reading_text, resp.reading_len)) return nullptr;
  if (!setStringElement(env, arr, 4, resp.segmented_reading_text, resp.segmented_reading_len)) {
    return nullptr;
  }

  std::string candMeta;
  if (resp.candidate_count > 0) {
    candMeta.reserve(static_cast<size_t>(resp.candidate_count) * 14u);
    char entry[48];
    for (uint32_t i = 0; i < resp.candidate_count; ++i) {
      if (i > 0) candMeta.push_back(';');
      const auto& c = resp.candidates[i];
      int en = std::snprintf(
          entry, sizeof(entry), "%u:%u:%u:%u",
          c.source,
          static_cast<unsigned>(c.span_start),
          static_cast<unsigned>(c.span_end),
          static_cast<unsigned>(c.is_full_sentence));
      if (en > 0) {
        size_t safeEn = (static_cast<size_t>(en) < sizeof(entry))
                            ? static_cast<size_t>(en)
                            : (sizeof(entry) - 1u);
        candMeta.append(entry, safeEn);
      }
    }
  }
  if (!setStringElement(env, arr, 5, candMeta.data(), candMeta.size())) return nullptr;

  for (uint32_t i = 0; i < resp.candidate_count; ++i) {
    if (!setStringElement(env, arr, static_cast<jsize>(6u + i), resp.candidates[i].text,
                          resp.candidates[i].text_len)) {
      return nullptr;
    }
  }
  return arr;
}

}  // namespace

extern "C" {

JNIEXPORT jint JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeAbiVersion(JNIEnv* /*env*/, jclass /*clazz*/) {
  return static_cast<jint>(fk_abi_version());
}

JNIEXPORT jlong JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeCreateFromFds(
    JNIEnv* env, jclass /*clazz*/,
    jint mcbFd, jlong mcbOff, jlong mcbLen,
    jint shFd, jlong shOff, jlong shLen,
    jint enFd, jlong enOff, jlong enLen,
    jint assocFd, jlong assocOff, jlong assocLen,
    jstring jOpenccDir,
    jboolean armorInit) {
  // Reject negative offsets / UNKNOWN_LENGTH (-1) before unsigned conversion (prevents mmap wrap UB)
  if (mcbFd < 0 || mcbOff < 0 || mcbLen <= 0) return 0L;
  if (shFd < 0 || shOff < 0 || shLen <= 0) return 0L;
  if (enFd < 0 || enOff < 0 || enLen <= 0) return 0L;
  const bool hasAssoc = (assocFd >= 0 && assocOff >= 0 && assocLen > 0);

  std::string opencc_dir_str;
  if (jOpenccDir && !jStringToUtf8NoNul(env, jOpenccDir, opencc_dir_str)) {
    return 0L;
  }

  fk_config_t cfg{};
  cfg.struct_size = sizeof(fk_config_t);
  cfg.abi_version = FK_ABI_VERSION;
  cfg.mcb_data = fk_asset_ref_t{nullptr, static_cast<int>(mcbFd), static_cast<uint64_t>(mcbOff),
                                static_cast<uint64_t>(mcbLen)};
  cfg.shorthand_dict = fk_asset_ref_t{nullptr, static_cast<int>(shFd), static_cast<uint64_t>(shOff),
                                      static_cast<uint64_t>(shLen)};
  cfg.symspell_en_dict = fk_asset_ref_t{nullptr, static_cast<int>(enFd), static_cast<uint64_t>(enOff),
                                        static_cast<uint64_t>(enLen)};
  cfg.assoc_phrases = hasAssoc
      ? fk_asset_ref_t{nullptr, static_cast<int>(assocFd), static_cast<uint64_t>(assocOff),
                       static_cast<uint64_t>(assocLen)}
      : fk_asset_ref_t{nullptr, -1, 0u, 0u};
  cfg.opencc_data_dir = opencc_dir_str.empty() ? nullptr : opencc_dir_str.c_str();
  cfg.armor_mode_init = armorInit ? 1u : 0u;

  fk_engine_t* handle = nullptr;
  fk_status_t st = fk_engine_create(&cfg, &handle);
  return (st == FK_OK && handle) ? reinterpret_cast<jlong>(handle) : 0L;
}

JNIEXPORT void JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeDestroy(JNIEnv* /*env*/, jclass /*clazz*/,
                                                        jlong handle) {
  if (handle != 0L) {
    fk_engine_destroy(reinterpret_cast<fk_engine_t*>(handle));
  }
}

// Returns String[] (6 header slots + candidates):
//   [0] = committedText
//   [1] = composingText
//   [2] = meta ("cursorUtf16,consumed,armorActive,syllableCount,activeSyllableCursor,activeSegStart,activeSegEnd,segmentEditActive")
//   [3] = readingText
//   [4] = segmentedReadingText
//   [5] = candidateMetaCsv ("src:spanStart:spanEnd:isFull;...")
//   [6..] = candidate strings (up to FK_MAX_CANDIDATES)
JNIEXPORT jobjectArray JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeProcessKey(
    JNIEnv* env, jclass /*clazz*/,
    jlong handle, jint eventType, jint keycode,
    jfloat normX, jfloat normY, jlong tsMs, jint flags) {
  if (handle == 0L) return nullptr;
  auto* eng = reinterpret_cast<fk_engine_t*>(handle);

  fk_key_event_t ev{};
  ev.struct_size = sizeof(fk_key_event_t);
  ev.event_type = static_cast<uint32_t>(eventType);
  ev.keycode = static_cast<uint32_t>(keycode);
  ev.bpmf_symbol_id = 0u;
  ev.norm_x = normX;
  ev.norm_y = normY;
  ev.ts_ms = static_cast<uint64_t>(tsMs);
  ev.flags = static_cast<uint32_t>(flags);

  fk_response_t resp{};
  if (fk_engine_process_key(eng, &ev, &resp) != FK_OK) {
    return nullptr;
  }
  return packResponseToStringArray(env, resp);
}

JNIEXPORT void JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeReset(JNIEnv* /*env*/, jclass /*clazz*/,
                                                      jlong handle) {
  if (handle != 0L) fk_engine_reset(reinterpret_cast<fk_engine_t*>(handle));
}

JNIEXPORT void JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeSetArmorMode(JNIEnv* /*env*/, jclass /*clazz*/,
                                                             jlong handle, jboolean enabled) {
  if (handle != 0L) {
    fk_engine_set_armor_mode(reinterpret_cast<fk_engine_t*>(handle), enabled ? 1 : 0);
  }
}

JNIEXPORT jint JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeSetOpenCcMode(JNIEnv* /*env*/, jclass /*clazz*/,
                                                              jlong handle, jint mode) {
  if (handle == 0L) return FK_ERR_INVALID_ARG;
  return static_cast<jint>(
      fk_engine_set_opencc_mode(reinterpret_cast<fk_engine_t*>(handle),
                                static_cast<fk_opencc_mode_t>(mode)));
}

JNIEXPORT jstring JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeConvertText(JNIEnv* env, jclass /*clazz*/,
                                                            jlong handle, jint mode,
                                                            jstring jInput) {
  if (handle == 0L || !jInput) return utf8ToJString(env, "", 0);
  std::string in_utf8 = jStringToUtf8(env, jInput);
  if (in_utf8.empty()) return utf8ToJString(env, "", 0);

  // OpenCC regional idioms (e.g. "U盘" -> "隨身碟") can expand >2x; retry with 4x cap on FK_ERR_OOM.
  size_t cap = in_utf8.size() * 2u + 64u;
  for (int attempt = 0; attempt < 2; ++attempt) {
    std::string out(cap, '\0');
    int32_t written = fk_engine_convert_text(
        reinterpret_cast<fk_engine_t*>(handle), static_cast<fk_opencc_mode_t>(mode),
        in_utf8.data(), in_utf8.size(), out.data(), out.size());
    if (written >= 0) {
      return utf8ToJString(env, out.data(), static_cast<size_t>(written));
    }
    if (written == FK_ERR_OOM) {
      cap = in_utf8.size() * 4u + 256u;
      continue;
    }
    break;
  }
  return jInput;
}

JNIEXPORT void JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeTrimMemory(JNIEnv* /*env*/, jclass /*clazz*/,
                                                           jlong handle, jint level) {
  if (handle != 0L) {
    fk_engine_trim_memory(reinterpret_cast<fk_engine_t*>(handle), static_cast<int>(level));
  }
}

JNIEXPORT jobjectArray JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativePredictNext(JNIEnv* env, jclass /*clazz*/,
                                                            jlong handle, jstring jPreceding) {
  if (handle == 0L) return nullptr;
  std::string in_utf8 = jPreceding ? jStringToUtf8(env, jPreceding) : std::string();

  fk_response_t resp{};
  fk_status_t st = fk_engine_predict_next(reinterpret_cast<fk_engine_t*>(handle),
                                          in_utf8.data(), in_utf8.size(), &resp);
  if (st != FK_OK) return nullptr;

  jclass strClass = env->FindClass("java/lang/String");
  if (!strClass || env->ExceptionCheck()) return nullptr;
  jobjectArray arr = env->NewObjectArray(static_cast<jsize>(resp.candidate_count), strClass, nullptr);
  env->DeleteLocalRef(strClass);
  if (!arr || env->ExceptionCheck()) return nullptr;
  for (uint32_t i = 0; i < resp.candidate_count; ++i) {
    if (!setStringElement(env, arr, static_cast<jsize>(i), resp.candidates[i].text,
                          resp.candidates[i].text_len)) {
      return nullptr;
    }
  }
  return arr;
}

JNIEXPORT void JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeSetPrecedingContext(
    JNIEnv* env, jclass /*clazz*/, jlong handle, jstring jPreceding) {
  if (handle == 0L) return;
  std::string in_utf8 = jPreceding ? jStringToUtf8(env, jPreceding) : std::string();
  fk_engine_set_preceding_context(reinterpret_cast<fk_engine_t*>(handle),
                                  in_utf8.empty() ? nullptr : in_utf8.data(),
                                  in_utf8.size());
}

JNIEXPORT jstring JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeLookupReading(JNIEnv* env, jclass /*clazz*/,
                                                              jlong handle, jstring jChar) {
  if (handle == 0L || !jChar) return utf8ToJString(env, "", 0);
  std::string in_utf8 = jStringToUtf8(env, jChar);
  if (in_utf8.empty()) return utf8ToJString(env, "", 0);

  char buf[64];
  int32_t written = fk_engine_lookup_reading(
      reinterpret_cast<fk_engine_t*>(handle), in_utf8.data(), in_utf8.size(), buf, sizeof(buf));
  if (written <= 0) return utf8ToJString(env, "", 0);
  return utf8ToJString(env, buf, static_cast<size_t>(written));
}

JNIEXPORT jint JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeLoadPinyinDictFd(JNIEnv* /*env*/, jclass /*clazz*/,
                                                                 jlong handle, jint fd, jlong off,
                                                                 jlong len) {
  if (handle == 0L || fd < 0 || off < 0 || len <= 0) return FK_ERR_INVALID_ARG;
  fk_asset_ref_t ref{nullptr, static_cast<int>(fd), static_cast<uint64_t>(off),
                     static_cast<uint64_t>(len)};
  return static_cast<jint>(
      fk_engine_load_pinyin_dict(reinterpret_cast<fk_engine_t*>(handle), &ref));
}

JNIEXPORT void JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeSetPinyinConfig(JNIEnv* /*env*/, jclass /*clazz*/,
                                                                jlong handle, jint scheme,
                                                                jint fuzzyMask) {
  if (handle != 0L) {
    fk_engine_set_pinyin_config(reinterpret_cast<fk_engine_t*>(handle),
                                static_cast<uint32_t>(scheme), static_cast<uint32_t>(fuzzyMask));
  }
}

JNIEXPORT void JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeSetZhuyinLayout(JNIEnv* /*env*/, jclass /*clazz*/,
                                                                jlong handle, jint layout) {
  if (handle != 0L) {
    fk_engine_set_zhuyin_layout(reinterpret_cast<fk_engine_t*>(handle),
                                static_cast<uint32_t>(layout));
  }
}

JNIEXPORT jobjectArray JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeDecodeGlide(JNIEnv* env, jclass /*clazz*/,
                                                            jlong handle, jfloatArray jXs,
                                                            jfloatArray jYs, jint sensitivity,
                                                            jint flags) {
  if (handle == 0L || !jXs || !jYs) return nullptr;
  jsize nX = env->GetArrayLength(jXs);
  jsize nY = env->GetArrayLength(jYs);
  jsize n = (nX < nY) ? nX : nY;
  if (n < 2) return nullptr;
  if (n > 256) n = 256;

  std::vector<float> xs(static_cast<size_t>(n));
  std::vector<float> ys(static_cast<size_t>(n));
  env->GetFloatArrayRegion(jXs, 0, n, xs.data());
  env->GetFloatArrayRegion(jYs, 0, n, ys.data());
  if (env->ExceptionCheck()) return nullptr;

  fk_response_t resp{};
  fk_status_t st = fk_engine_decode_glide(reinterpret_cast<fk_engine_t*>(handle), xs.data(),
                                          ys.data(), static_cast<size_t>(n),
                                          static_cast<uint32_t>(sensitivity),
                                          static_cast<uint32_t>(flags), &resp);
  if (st != FK_OK || resp.candidate_count == 0) return nullptr;

  jclass strClass = env->FindClass("java/lang/String");
  if (!strClass || env->ExceptionCheck()) return nullptr;
  jobjectArray arr = env->NewObjectArray(static_cast<jsize>(resp.candidate_count), strClass, nullptr);
  env->DeleteLocalRef(strClass);
  if (!arr || env->ExceptionCheck()) return nullptr;
  for (uint32_t i = 0; i < resp.candidate_count; ++i) {
    if (!setStringElement(env, arr, static_cast<jsize>(i), resp.candidates[i].text,
                          resp.candidates[i].text_len)) {
      return nullptr;
    }
  }
  return arr;
}

JNIEXPORT jobjectArray JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeDecodeZhuyinGlide(JNIEnv* env, jclass /*clazz*/,
                                                                  jlong handle, jfloatArray jXs,
                                                                  jfloatArray jYs, jint sensitivity,
                                                                  jint flags) {
  if (handle == 0L || !jXs || !jYs) return nullptr;
  jsize nX = env->GetArrayLength(jXs);
  jsize nY = env->GetArrayLength(jYs);
  jsize n = (nX < nY) ? nX : nY;
  if (n < 2) return nullptr;
  if (n > 256) n = 256;

  std::vector<float> xs(static_cast<size_t>(n));
  std::vector<float> ys(static_cast<size_t>(n));
  env->GetFloatArrayRegion(jXs, 0, n, xs.data());
  env->GetFloatArrayRegion(jYs, 0, n, ys.data());
  if (env->ExceptionCheck()) return nullptr;

  fk_response_t resp{};
  fk_status_t st = fk_engine_decode_zhuyin_glide(reinterpret_cast<fk_engine_t*>(handle), xs.data(),
                                                 ys.data(), static_cast<size_t>(n),
                                                 static_cast<uint32_t>(sensitivity),
                                                 static_cast<uint32_t>(flags), &resp);
  if (st != FK_OK) return nullptr;
  return packResponseToStringArray(env, resp);
}

JNIEXPORT jstring JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeLookupPinyin(JNIEnv* env, jclass /*clazz*/,
                                                             jlong handle, jstring jChar) {
  if (handle == 0L || !jChar) return utf8ToJString(env, "", 0);
  std::string in_utf8 = jStringToUtf8(env, jChar);
  if (in_utf8.empty()) return utf8ToJString(env, "", 0);
  char buf[64];
  int32_t written = fk_engine_lookup_pinyin(
      reinterpret_cast<fk_engine_t*>(handle), in_utf8.data(), in_utf8.size(), buf, sizeof(buf));
  if (written <= 0) return utf8ToJString(env, "", 0);
  return utf8ToJString(env, buf, static_cast<size_t>(written));
}

JNIEXPORT void JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeSetUserDbMode(JNIEnv* /*env*/, jclass /*clazz*/,
                                                              jlong handle, jint mode) {
  if (handle != 0L) {
    fk_engine_set_user_db_mode(reinterpret_cast<fk_engine_t*>(handle), static_cast<uint32_t>(mode));
  }
}

JNIEXPORT void JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeImportUserBoost(JNIEnv* env, jclass /*clazz*/,
                                                                jlong handle, jstring jNs,
                                                                jstring jKey, jstring jPhrase,
                                                                jint count) {
  if (handle == 0L || !jNs || !jKey || !jPhrase || count <= 0) return;
  std::string ns = jStringToUtf8(env, jNs);
  std::string key = jStringToUtf8(env, jKey);
  std::string phrase = jStringToUtf8(env, jPhrase);
  fk_engine_import_user_boost(reinterpret_cast<fk_engine_t*>(handle), ns.c_str(), key.c_str(),
                              phrase.c_str(), static_cast<uint32_t>(count));
}

JNIEXPORT void JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeImportUserBoostBatch(
    JNIEnv* env, jclass /*clazz*/, jlong handle, jobjectArray jNsArr, jobjectArray jKeyArr,
    jobjectArray jPhraseArr, jintArray jCountArr, jboolean clearFirst) {
  if (handle == 0L) return;
  auto* eng = reinterpret_cast<fk_engine_t*>(handle);
  if (clearFirst == JNI_TRUE) {
    fk_engine_clear_user_boosts(eng);
  }
  if (!jNsArr || !jKeyArr || !jPhraseArr || !jCountArr) return;
  jsize n = env->GetArrayLength(jCountArr);
  if (n <= 0) return;
  if (env->GetArrayLength(jNsArr) < n || env->GetArrayLength(jKeyArr) < n ||
      env->GetArrayLength(jPhraseArr) < n) {
    return;
  }
  jint* counts = env->GetIntArrayElements(jCountArr, nullptr);
  if (!counts) {
    if (env->ExceptionCheck()) env->ExceptionClear();
    return;
  }
  for (jsize i = 0; i < n; ++i) {
    if (counts[i] <= 0) continue;
    auto jNs = static_cast<jstring>(env->GetObjectArrayElement(jNsArr, i));
    if (env->ExceptionCheck()) {
      env->ExceptionClear();
      break;
    }
    auto jKey = static_cast<jstring>(env->GetObjectArrayElement(jKeyArr, i));
    if (env->ExceptionCheck()) {
      if (jNs) env->DeleteLocalRef(jNs);
      env->ExceptionClear();
      break;
    }
    auto jPhrase = static_cast<jstring>(env->GetObjectArrayElement(jPhraseArr, i));
    if (env->ExceptionCheck()) {
      if (jNs) env->DeleteLocalRef(jNs);
      if (jKey) env->DeleteLocalRef(jKey);
      env->ExceptionClear();
      break;
    }
    if (jNs && jKey && jPhrase) {
      std::string ns = jStringToUtf8(env, jNs);
      std::string key = jStringToUtf8(env, jKey);
      std::string phrase = jStringToUtf8(env, jPhrase);
      if (ns.find('\0') == std::string::npos && key.find('\0') == std::string::npos &&
          phrase.find('\0') == std::string::npos) {
        fk_engine_import_user_boost(eng, ns.c_str(), key.c_str(), phrase.c_str(),
                                    static_cast<uint32_t>(counts[i]));
      }
    }
    if (jNs) env->DeleteLocalRef(jNs);
    if (jKey) env->DeleteLocalRef(jKey);
    if (jPhrase) env->DeleteLocalRef(jPhrase);
  }
  env->ReleaseIntArrayElements(jCountArr, counts, JNI_ABORT);
}

JNIEXPORT jint JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeRemoveUserBoost(
    JNIEnv* env, jclass /*clazz*/, jlong handle, jstring jNs, jstring jKey, jstring jPhrase) {
  if (handle == 0L || !jNs || !jKey || !jPhrase) return FK_ERR_INVALID_ARG;
  std::string ns = jStringToUtf8(env, jNs);
  std::string key = jStringToUtf8(env, jKey);
  std::string phrase = jStringToUtf8(env, jPhrase);
  if (ns.find('\0') != std::string::npos || key.find('\0') != std::string::npos ||
      phrase.find('\0') != std::string::npos) {
    return FK_ERR_INVALID_ARG;
  }
  return static_cast<jint>(fk_engine_remove_user_boost(
      reinterpret_cast<fk_engine_t*>(handle), ns.c_str(), key.c_str(), phrase.c_str()));
}

JNIEXPORT void JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeClearUserBoosts(JNIEnv* /*env*/, jclass /*clazz*/,
                                                                jlong handle) {
  if (handle != 0L) {
    fk_engine_clear_user_boosts(reinterpret_cast<fk_engine_t*>(handle));
  }
}

JNIEXPORT jint JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeSetUserPhrases(
    JNIEnv* env, jclass /*clazz*/, jlong handle, jstring jUtf8Lines) {
  if (handle == 0L || !jUtf8Lines) return FK_ERR_INVALID_ARG;
  std::string lines = jStringToUtf8(env, jUtf8Lines);
  if (lines.find('\0') != std::string::npos) {
    fk_secure_zero(lines.data(), lines.size());
    return FK_ERR_INVALID_ARG;
  }
  fk_status_t st = fk_engine_set_user_phrases(
      reinterpret_cast<fk_engine_t*>(handle), lines.data(), lines.size());
  if (!lines.empty()) {
    fk_secure_zero(lines.data(), lines.size());
  }
  return static_cast<jint>(st);
}

JNIEXPORT void JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeClearUserPhrases(
    JNIEnv* /*env*/, jclass /*clazz*/, jlong handle) {
  if (handle != 0L) {
    fk_engine_clear_user_phrases(reinterpret_cast<fk_engine_t*>(handle));
  }
}

JNIEXPORT jstring JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativePopLearnedEvent(JNIEnv* env, jclass /*clazz*/,
                                                                jlong handle) {
  if (handle == 0L) return nullptr;
  char buf[2048];
  jstring res = nullptr;
  for (int attempt = 0; attempt < 16; ++attempt) {
    int32_t written = fk_engine_pop_learned_event(reinterpret_cast<fk_engine_t*>(handle), buf, sizeof(buf));
    if (written == FK_ERR_OOM) {
      // Oversized entry was dropped by the engine; continue draining shorter queued events.
      continue;
    }
    if (written > 0) {
      res = utf8ToJString(env, buf, static_cast<size_t>(written));
    }
    break;
  }
  fk_secure_zero(buf, sizeof(buf));
  return res;
}

JNIEXPORT jstring JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeGetMetricsJson(JNIEnv* env, jclass /*clazz*/,
                                                               jlong handle) {
  if (handle == 0L) return utf8ToJString(env, "{}", 2);
  fk_metrics_t m{};
  m.struct_size = sizeof(fk_metrics_t);
  if (fk_engine_get_metrics(reinterpret_cast<const fk_engine_t*>(handle), &m) != FK_OK) {
    return utf8ToJString(env, "{}", 2);
  }
  char buf[640];
  int n = std::snprintf(
      buf, sizeof(buf),
      "{\"abi\":%u,\"cold_start_us\":%llu,\"keystrokes\":%llu,\"p50_us\":%llu,"
      "\"p95_us\":%llu,\"p99_us\":%llu,\"mapped_bytes\":%llu,\"arena_peak\":%llu,"
      "\"opencc_loaded\":%u,\"armor_active\":%u,\"user_db_mode\":%u,\"errors\":%u,"
      "\"active_packs\":%u,\"dictpatch_loaded\":%u,\"style_profile\":%u,"
      "\"ngram_loaded\":%u,\"ngram_hit_rate_permille\":%u}",
      m.abi_version,
      static_cast<unsigned long long>(m.cold_start_us),
      static_cast<unsigned long long>(m.total_keystrokes),
      static_cast<unsigned long long>(m.decode_p50_us),
      static_cast<unsigned long long>(m.decode_p95_us),
      static_cast<unsigned long long>(m.decode_p99_us),
      static_cast<unsigned long long>(m.mapped_dict_bytes),
      static_cast<unsigned long long>(m.arena_peak_bytes),
      m.opencc_loaded, m.armor_active, m.user_db_mode, m.error_count,
      m.active_packs_count, m.dictpatch_loaded, m.style_profile,
      m.ngram_loaded, m.ngram_hit_rate_permille);
  if (n <= 0) return utf8ToJString(env, "{}", 2);
  size_t out_n = (static_cast<size_t>(n) < sizeof(buf)) ? static_cast<size_t>(n) : (sizeof(buf) - 1u);
  return utf8ToJString(env, buf, out_n);
}

JNIEXPORT jint JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeMountPackPath(
    JNIEnv* env, jclass /*clazz*/, jlong handle, jstring jPackId, jstring jPath,
    jint priority, jint weightX100) {
  if (handle == 0L || !jPackId || !jPath) return FK_ERR_INVALID_ARG;
  std::string packId;
  std::string path;
  if (!jStringToUtf8NoNul(env, jPackId, packId) || !jStringToUtf8NoNul(env, jPath, path)) {
    return FK_ERR_INVALID_ARG;
  }
  fk_asset_ref_t ref{path.c_str(), -1, 0, 0};
  return static_cast<jint>(fk_engine_mount_pack(
      reinterpret_cast<fk_engine_t*>(handle), packId.c_str(), &ref, priority, weightX100));
}

JNIEXPORT jint JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeUnmountPack(
    JNIEnv* env, jclass /*clazz*/, jlong handle, jstring jPackId) {
  if (handle == 0L || !jPackId) return FK_ERR_INVALID_ARG;
  std::string packId;
  if (!jStringToUtf8NoNul(env, jPackId, packId)) return FK_ERR_INVALID_ARG;
  return static_cast<jint>(fk_engine_unmount_pack(
      reinterpret_cast<fk_engine_t*>(handle), packId.c_str()));
}

JNIEXPORT jint JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeApplyDictPatchPath(
    JNIEnv* env, jclass /*clazz*/, jlong handle, jstring jPath) {
  if (handle == 0L || !jPath) return FK_ERR_INVALID_ARG;
  std::string path;
  if (!jStringToUtf8NoNul(env, jPath, path)) return FK_ERR_INVALID_ARG;
  fk_asset_ref_t ref{path.c_str(), -1, 0, 0};
  return static_cast<jint>(fk_engine_apply_dictpatch(
      reinterpret_cast<fk_engine_t*>(handle), &ref));
}

JNIEXPORT void JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeClearDictPatch(
    JNIEnv* /*env*/, jclass /*clazz*/, jlong handle) {
  if (handle == 0L) return;
  fk_engine_clear_dictpatch(reinterpret_cast<fk_engine_t*>(handle));
}

JNIEXPORT void JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeSetStyleProfile(
    JNIEnv* /*env*/, jclass /*clazz*/, jlong handle, jint style) {
  if (handle == 0L) return;
  fk_engine_set_style_profile(reinterpret_cast<fk_engine_t*>(handle),
                              static_cast<fk_style_profile_t>(style));
}

JNIEXPORT jint JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeLoadNgramTablePath(
    JNIEnv* env, jclass /*clazz*/, jlong handle, jstring jPath) {
  if (handle == 0L || !jPath) return FK_ERR_INVALID_ARG;
  std::string path;
  if (!jStringToUtf8NoNul(env, jPath, path)) return FK_ERR_INVALID_ARG;
  fk_asset_ref_t ref{path.c_str(), -1, 0, 0};
  return static_cast<jint>(fk_engine_load_ngram_table(
      reinterpret_cast<fk_engine_t*>(handle), &ref));
}

JNIEXPORT void JNICALL
Java_com_keyboardwander_coreffi_NativeCoreEngine_nativeClearNgramTable(
    JNIEnv* /*env*/, jclass /*clazz*/, jlong handle) {
  if (handle == 0L) return;
  fk_engine_clear_ngram_table(reinterpret_cast<fk_engine_t*>(handle));
}

JNIEXPORT jbyteArray JNICALL
Java_com_keyboardwander_coreffi_NativeCrypto_nativeEncryptBackup(JNIEnv* env, jclass /*clazz*/,
                                                          jbyteArray jPlain, jbyteArray jPassword) {
  if (!jPlain || !jPassword) return nullptr;
  jsize passLen = env->GetArrayLength(jPassword);
  if (passLen <= 0 || passLen > 4096) return nullptr;
  jsize plainLen = env->GetArrayLength(jPlain);
  if (plainLen < 0 || static_cast<size_t>(plainLen) > 32u * 1024u * 1024u) return nullptr;

  std::vector<uint8_t> pass;
  std::vector<uint8_t> plain;
  try {
    pass.resize(static_cast<size_t>(passLen));
    env->GetByteArrayRegion(jPassword, 0, passLen, reinterpret_cast<jbyte*>(pass.data()));
    if (env->ExceptionCheck()) {
      fk_secure_zero(pass.data(), pass.size());
      return nullptr;
    }
    plain.resize(static_cast<size_t>(plainLen));
    if (plainLen > 0) {
      env->GetByteArrayRegion(jPlain, 0, plainLen, reinterpret_cast<jbyte*>(plain.data()));
      if (env->ExceptionCheck()) {
        fk_secure_zero(plain.data(), plain.size());
        fk_secure_zero(pass.data(), pass.size());
        return nullptr;
      }
    }
    std::vector<uint8_t> out(plain.size() + FK_BACKUP_OVERHEAD_BYTES);
    size_t outLen = 0;
    fk_status_t st = fk_backup_encrypt(plain.data(), plain.size(),
                                       reinterpret_cast<const char*>(pass.data()), pass.size(),
                                       out.data(), out.size(), &outLen);
    if (!plain.empty()) fk_secure_zero(plain.data(), plain.size());
    fk_secure_zero(pass.data(), pass.size());
    if (st != FK_OK || outLen == 0) return nullptr;

    jbyteArray res = env->NewByteArray(static_cast<jsize>(outLen));
    if (!res) return nullptr;
    env->SetByteArrayRegion(res, 0, static_cast<jsize>(outLen), reinterpret_cast<const jbyte*>(out.data()));
    return res;
  } catch (...) {
    if (!plain.empty()) fk_secure_zero(plain.data(), plain.size());
    if (!pass.empty()) fk_secure_zero(pass.data(), pass.size());
    return nullptr;
  }
}

JNIEXPORT jbyteArray JNICALL
Java_com_keyboardwander_coreffi_NativeCrypto_nativeDecryptBackup(JNIEnv* env, jclass /*clazz*/,
                                                          jbyteArray jBlob, jbyteArray jPassword) {
  if (!jBlob || !jPassword) return nullptr;
  jsize passLen = env->GetArrayLength(jPassword);
  if (passLen <= 0 || passLen > 4096) return nullptr;
  jsize blobLen = env->GetArrayLength(jBlob);
  if (blobLen < static_cast<jsize>(FK_BACKUP_OVERHEAD_BYTES) ||
      static_cast<size_t>(blobLen) > 33u * 1024u * 1024u) {
    return nullptr;
  }

  std::vector<uint8_t> pass;
  try {
    pass.resize(static_cast<size_t>(passLen));
    env->GetByteArrayRegion(jPassword, 0, passLen, reinterpret_cast<jbyte*>(pass.data()));
    if (env->ExceptionCheck()) {
      fk_secure_zero(pass.data(), pass.size());
      return nullptr;
    }
    std::vector<uint8_t> blob(static_cast<size_t>(blobLen));
    env->GetByteArrayRegion(jBlob, 0, blobLen, reinterpret_cast<jbyte*>(blob.data()));
    if (env->ExceptionCheck()) {
      fk_secure_zero(pass.data(), pass.size());
      return nullptr;
    }
    size_t cap = static_cast<size_t>(blobLen) - FK_BACKUP_OVERHEAD_BYTES;
    std::vector<uint8_t> out(cap > 0 ? cap : 1u);
    size_t outLen = 0;
    fk_status_t st = fk_backup_decrypt(blob.data(), blob.size(),
                                       reinterpret_cast<const char*>(pass.data()), pass.size(),
                                       out.data(), out.size(), &outLen);
    fk_secure_zero(pass.data(), pass.size());
    if (st != FK_OK) {
      fk_secure_zero(out.data(), out.size());
      return nullptr;
    }

    jbyteArray res = env->NewByteArray(static_cast<jsize>(outLen));
    if (res && outLen > 0) {
      env->SetByteArrayRegion(res, 0, static_cast<jsize>(outLen), reinterpret_cast<const jbyte*>(out.data()));
    }
    fk_secure_zero(out.data(), out.size());
    return res;
  } catch (...) {
    if (!pass.empty()) fk_secure_zero(pass.data(), pass.size());
    return nullptr;
  }
}

JNIEXPORT jboolean JNICALL
Java_com_keyboardwander_coreffi_NativeCrypto_nativeVerifyEd25519(JNIEnv* env, jclass /*clazz*/,
                                                          jbyteArray jMsg, jbyteArray jSig,
                                                          jbyteArray jPk) {
  if (!jMsg || !jSig || !jPk) return JNI_FALSE;
  if (env->GetArrayLength(jSig) != 64 || env->GetArrayLength(jPk) != 32) return JNI_FALSE;
  jsize msgLen = env->GetArrayLength(jMsg);
  if (msgLen < 0 || static_cast<size_t>(msgLen) > 32u * 1024u * 1024u) return JNI_FALSE;
  try {
    std::vector<uint8_t> msg(static_cast<size_t>(msgLen));
    if (msgLen > 0) {
      env->GetByteArrayRegion(jMsg, 0, msgLen, reinterpret_cast<jbyte*>(msg.data()));
      if (env->ExceptionCheck()) return JNI_FALSE;
    }
    uint8_t sig[64];
    uint8_t pk[32];
    env->GetByteArrayRegion(jSig, 0, 64, reinterpret_cast<jbyte*>(sig));
    env->GetByteArrayRegion(jPk, 0, 32, reinterpret_cast<jbyte*>(pk));
    if (env->ExceptionCheck()) return JNI_FALSE;
    return (fk_ed25519_verify(msg.data(), msg.size(), sig, pk) == FK_OK) ? JNI_TRUE : JNI_FALSE;
  } catch (...) {
    return JNI_FALSE;
  }
}

static jstring bytes64ToHexJString(JNIEnv* env, const uint8_t digest[64]) {
  static constexpr char kHex[] = "0123456789abcdef";
  char out[128];
  for (size_t i = 0; i < 64; ++i) {
    out[i * 2] = kHex[(digest[i] >> 4) & 0x0Fu];
    out[i * 2 + 1] = kHex[digest[i] & 0x0Fu];
  }
  return utf8ToJString(env, out, 128u);
}

JNIEXPORT jstring JNICALL
Java_com_keyboardwander_coreffi_NativeCrypto_nativeBlake3Hex512(JNIEnv* env, jclass /*clazz*/,
                                                         jbyteArray jData) {
  if (!jData) return nullptr;
  jsize len = env->GetArrayLength(jData);
  if (len < 0 || static_cast<size_t>(len) > 32u * 1024u * 1024u) return nullptr;
  try {
    std::vector<uint8_t> data(static_cast<size_t>(len));
    if (len > 0) {
      env->GetByteArrayRegion(jData, 0, len, reinterpret_cast<jbyte*>(data.data()));
      if (env->ExceptionCheck()) return nullptr;
    }
    uint8_t digest[64];
    if (fk_blake3_512(data.data(), data.size(), digest) != FK_OK) return nullptr;
    return bytes64ToHexJString(env, digest);
  } catch (...) {
    return nullptr;
  }
}

JNIEXPORT jstring JNICALL
Java_com_keyboardwander_coreffi_NativeCrypto_nativeBlake3File512(JNIEnv* env, jclass /*clazz*/,
                                                          jstring jPath) {
  if (!jPath) return nullptr;
  std::string path;
  if (!jStringToUtf8NoNul(env, jPath, path) || path.empty()) return nullptr;
  uint8_t digest[64];
  if (fk_blake3_512_file(path.c_str(), digest) != FK_OK) return nullptr;
  return bytes64ToHexJString(env, digest);
}

JNIEXPORT jstring JNICALL
Java_com_keyboardwander_coreffi_NativeCrypto_nativeSha512File(JNIEnv* env, jclass /*clazz*/,
                                                       jstring jPath) {
  if (!jPath) return nullptr;
  std::string path;
  if (!jStringToUtf8NoNul(env, jPath, path) || path.empty()) return nullptr;
  uint8_t digest[64];
  if (fk_sha512_file(path.c_str(), digest) != FK_OK) return nullptr;
  return bytes64ToHexJString(env, digest);
}

JNIEXPORT jboolean JNICALL
Java_com_keyboardwander_coreffi_NativeCrypto_nativeVerifyHybrid(JNIEnv* env, jclass /*clazz*/,
                                                         jbyteArray jMsg,
                                                         jbyteArray jEdSig, jbyteArray jEdPk,
                                                         jbyteArray jPqSig, jbyteArray jPqPk) {
  if (!jMsg || !jEdSig || !jEdPk || !jPqSig || !jPqPk) return JNI_FALSE;
  if (env->GetArrayLength(jEdSig) != 64 || env->GetArrayLength(jEdPk) != 32) return JNI_FALSE;
  jsize pqSigLen = env->GetArrayLength(jPqSig);
  jsize pqPkLen = env->GetArrayLength(jPqPk);
  if (pqSigLen != static_cast<jsize>(FK_MLDSA65_SIG_BYTES) ||
      pqPkLen != static_cast<jsize>(FK_MLDSA65_PK_BYTES)) {
    return JNI_FALSE;
  }
  jsize msgLen = env->GetArrayLength(jMsg);
  if (msgLen < 0 || static_cast<size_t>(msgLen) > 32u * 1024u * 1024u) return JNI_FALSE;

  try {
    std::vector<uint8_t> msg(static_cast<size_t>(msgLen));
    if (msgLen > 0) {
      env->GetByteArrayRegion(jMsg, 0, msgLen, reinterpret_cast<jbyte*>(msg.data()));
      if (env->ExceptionCheck()) return JNI_FALSE;
    }
    uint8_t edSig[64], edPk[32];
    env->GetByteArrayRegion(jEdSig, 0, 64, reinterpret_cast<jbyte*>(edSig));
    env->GetByteArrayRegion(jEdPk, 0, 32, reinterpret_cast<jbyte*>(edPk));
    std::vector<uint8_t> pqSig(static_cast<size_t>(pqSigLen));
    std::vector<uint8_t> pqPk(static_cast<size_t>(pqPkLen));
    env->GetByteArrayRegion(jPqSig, 0, pqSigLen, reinterpret_cast<jbyte*>(pqSig.data()));
    env->GetByteArrayRegion(jPqPk, 0, pqPkLen, reinterpret_cast<jbyte*>(pqPk.data()));
    if (env->ExceptionCheck()) return JNI_FALSE;

    return (fk_hybrid_verify(msg.data(), msg.size(), edSig, edPk, pqSig.data(), pqSig.size(),
                             pqPk.data(), pqPk.size()) == FK_OK)
               ? JNI_TRUE
               : JNI_FALSE;
  } catch (...) {
    return JNI_FALSE;
  }
}

}  // extern "C"
