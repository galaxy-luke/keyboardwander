#include <jni.h>
#include <sched.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <time.h>

#include <algorithm>
#include <string>
#include <vector>

#include "tinyasr.h"

namespace {

constexpr jint kMaxPushSamples = 160000;  // 10s @ 16 kHz hard safety cap per JNI push.

double monotonic_clock_sec(void) {
    struct timespec ts {};
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) {
        return 0.0;
    }
    return static_cast<double>(ts.tv_sec) + static_cast<double>(ts.tv_nsec) * 1e-9;
}

int pin_to_big_cores(void) {
    int cap[CPU_SETSIZE];
    int n = 0;
    int max_cap = 0;
    int big = 0;
    for (; n < CPU_SETSIZE; ++n) {
        char path[64];
        snprintf(path, sizeof(path), "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
        FILE* f = fopen(path, "r");
        if (f == nullptr) break;
        if (fscanf(f, "%d", &cap[n]) != 1) cap[n] = 0;
        fclose(f);
        if (cap[n] > max_cap) max_cap = cap[n];
    }
    cpu_set_t set;
    CPU_ZERO(&set);
    for (int i = 0; i < n; ++i) {
        if (max_cap > 0 && cap[i] * 10 >= max_cap * 9) {
            CPU_SET(i, &set);
            ++big;
        }
    }
    if (big > 0) {
        sched_setaffinity(0, sizeof(set), &set);
    }
    return std::max(0, std::min(big, 4));
}

void volatile_zero_floats(float* p, size_t n) {
    if (p == nullptr || n == 0) return;
    volatile float* vp = p;
    for (size_t i = 0; i < n; ++i) {
        vp[i] = 0.0f;
    }
}

bool copy_jstring_no_nul(JNIEnv* env, jstring s, std::string& out) {
    out.clear();
    if (s == nullptr) return false;
    const jsize u16_len = env->GetStringLength(s);
    if (u16_len <= 0) return false;
    const jchar* u16 = env->GetStringChars(s, nullptr);
    if (u16 == nullptr) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return false;
    }
    bool u16_has_nul = false;
    for (jsize i = 0; i < u16_len; ++i) {
        if (u16[i] == 0) {
            u16_has_nul = true;
            break;
        }
    }
    env->ReleaseStringChars(s, u16);
    if (u16_has_nul) return false;

    const jsize utf8_len = env->GetStringUTFLength(s);
    if (utf8_len <= 0) return false;
    const char* chars = env->GetStringUTFChars(s, nullptr);
    if (chars == nullptr) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return false;
    }
    const bool has_nul = (memchr(chars, '\0', static_cast<size_t>(utf8_len)) != nullptr);
    if (!has_nul) {
        out.assign(chars, static_cast<size_t>(utf8_len));
    }
    env->ReleaseStringUTFChars(s, chars);
    return !has_nul && !out.empty();
}

void write_err_out(JNIEnv* env, jobjectArray err_out, const char* msg) {
    if (err_out == nullptr || msg == nullptr) return;
    if (env->GetArrayLength(err_out) < 1) return;
    char safe[512];
    size_t i = 0;
    for (; i + 1 < sizeof(safe) && msg[i] != '\0'; ++i) {
        const unsigned char c = static_cast<unsigned char>(msg[i]);
        safe[i] = (c >= 0x20 && c <= 0x7E) ? static_cast<char>(c) : '?';
    }
    safe[i] = '\0';
    jstring js = env->NewStringUTF(safe);
    if (js == nullptr) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return;
    }
    env->SetObjectArrayElement(err_out, 0, js);
    if (env->ExceptionCheck()) env->ExceptionClear();
    env->DeleteLocalRef(js);
}

jbyteArray to_utf8_byte_array(JNIEnv* env, const char* s) {
    if (s == nullptr) return nullptr;
    const size_t len = strlen(s);
    if (len == 0) return nullptr;
    jbyteArray arr = env->NewByteArray(static_cast<jsize>(len));
    if (arr == nullptr) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return nullptr;
    }
    env->SetByteArrayRegion(arr, 0, static_cast<jsize>(len), reinterpret_cast<const jbyte*>(s));
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        env->DeleteLocalRef(arr);
        return nullptr;
    }
    return arr;
}

}  // namespace

extern "C" {

JNIEXPORT jint JNICALL
Java_com_keyboardwander_offlineai_TinyAsrNative_nativeVersion(JNIEnv*, jclass) {
    return static_cast<jint>(tinyasr_version());
}

JNIEXPORT jint JNICALL
Java_com_keyboardwander_offlineai_TinyAsrNative_nativePinCurrentThreadToBigCores(JNIEnv*, jclass) {
    return static_cast<jint>(pin_to_big_cores());
}

JNIEXPORT jlong JNICALL
Java_com_keyboardwander_offlineai_TinyAsrNative_nativeLoadModel(
    JNIEnv* env,
    jclass,
    jstring asr_path_j,
    jstring vad_path_j,
    jint threads_j,
    jobjectArray err_out) {
    std::string asr_path;
    std::string vad_path;
    if (!copy_jstring_no_nul(env, asr_path_j, asr_path) ||
        !copy_jstring_no_nul(env, vad_path_j, vad_path)) {
        write_err_out(env, err_out, "invalid model or VAD path");
        return 0;
    }

    char err[512];
    memset(err, 0, sizeof(err));
    tinyasr_models* m = tinyasr_load_file(asr_path.c_str(), vad_path.c_str(), err, sizeof(err));
    if (m == nullptr) {
        write_err_out(env, err_out, err[0] != '\0' ? err : "tinyasr_load_file failed");
        return 0;
    }

    int threads = static_cast<int>(threads_j);
    if (threads <= 0) {
        const int big = pin_to_big_cores();
        threads = (big > 0) ? std::min(big, 3) : 1;
    } else {
        threads = std::max(1, std::min(threads, 4));
    }
    tinyasr_set_threads(m, static_cast<uint32_t>(threads));
    return reinterpret_cast<jlong>(m);
}

JNIEXPORT void JNICALL
Java_com_keyboardwander_offlineai_TinyAsrNative_nativeFreeModel(JNIEnv*, jclass, jlong model_ptr) {
    if (model_ptr == 0) return;
    tinyasr_free(reinterpret_cast<tinyasr_models*>(model_ptr));
}

JNIEXPORT jlong JNICALL
Java_com_keyboardwander_offlineai_TinyAsrNative_nativeSessionNew(
    JNIEnv* env,
    jclass,
    jlong model_ptr,
    jstring lang_j,
    jint beam_j,
    jboolean low_cpu_j,
    jobjectArray err_out) {
    if (model_ptr == 0) {
        write_err_out(env, err_out, "model pointer is null");
        return 0;
    }
    std::string lang;
    if (!copy_jstring_no_nul(env, lang_j, lang)) {
        write_err_out(env, err_out, "invalid language code");
        return 0;
    }

    const uint32_t beam = (beam_j <= 0) ? 0u : static_cast<uint32_t>(std::min(static_cast<int>(beam_j), 8));
    char err[512];
    memset(err, 0, sizeof(err));
    tinyasr_session* s = tinyasr_session_new(
        reinterpret_cast<const tinyasr_models*>(model_ptr),
        lang.c_str(),
        monotonic_clock_sec,
        beam,
        low_cpu_j == JNI_TRUE ? 1 : 0,
        err,
        sizeof(err));
    if (s == nullptr) {
        write_err_out(env, err_out, err[0] != '\0' ? err : "tinyasr_session_new failed");
        return 0;
    }
    return reinterpret_cast<jlong>(s);
}

JNIEXPORT jbyteArray JNICALL
Java_com_keyboardwander_offlineai_TinyAsrNative_nativeSessionPush(
    JNIEnv* env,
    jclass,
    jlong session_ptr,
    jfloatArray pcm_j,
    jint count_j) {
    if (session_ptr == 0 || pcm_j == nullptr || count_j <= 0) return nullptr;
    const jsize arr_len = env->GetArrayLength(pcm_j);
    if (arr_len <= 0) return nullptr;
    const jint clamped = std::min(std::min(count_j, arr_len), kMaxPushSamples);
    if (clamped <= 0) return nullptr;

    std::vector<float> buf(static_cast<size_t>(clamped));
    env->GetFloatArrayRegion(pcm_j, 0, clamped, buf.data());
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        volatile_zero_floats(buf.data(), buf.size());
        return nullptr;
    }

    const char* json = tinyasr_session_push(
        reinterpret_cast<tinyasr_session*>(session_ptr),
        buf.data(),
        buf.size());
    volatile_zero_floats(buf.data(), buf.size());
    return to_utf8_byte_array(env, json);
}

JNIEXPORT jbyteArray JNICALL
Java_com_keyboardwander_offlineai_TinyAsrNative_nativeSessionFinish(
    JNIEnv* env,
    jclass,
    jlong session_ptr) {
    if (session_ptr == 0) return nullptr;
    const char* json = tinyasr_session_finish(reinterpret_cast<tinyasr_session*>(session_ptr));
    return to_utf8_byte_array(env, json);
}

JNIEXPORT void JNICALL
Java_com_keyboardwander_offlineai_TinyAsrNative_nativeSessionFree(JNIEnv*, jclass, jlong session_ptr) {
    if (session_ptr == 0) return;
    tinyasr_session_free(reinterpret_cast<tinyasr_session*>(session_ptr));
}

}  // extern "C"
