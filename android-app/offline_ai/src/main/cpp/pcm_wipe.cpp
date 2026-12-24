#include <jni.h>
#include <malloc.h>
#include <cstddef>
#include <cstdint>

namespace {

inline void volatileZeroBytes(void* p, size_t n) {
  auto* b = static_cast<volatile uint8_t*>(p);
  while (n > 0 && (reinterpret_cast<uintptr_t>(b) & (sizeof(uint64_t) - 1)) != 0) {
    *b++ = 0u;
    --n;
  }
  auto* w = reinterpret_cast<volatile uint64_t*>(b);
  while (n >= sizeof(uint64_t)) {
    *w++ = 0ull;
    n -= sizeof(uint64_t);
  }
  b = reinterpret_cast<volatile uint8_t*>(w);
  while (n > 0) {
    *b++ = 0u;
    --n;
  }
}

}  // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_com_keyboardwander_offlineai_NativePcmWipe_nativeScrubDirectBuffer(
    JNIEnv* env, jclass /*clazz*/, jobject directBuf, jint byteCount) {
  if (!directBuf || byteCount <= 0) return;
  void* ptr = env->GetDirectBufferAddress(directBuf);
  jlong cap = env->GetDirectBufferCapacity(directBuf);
  if (!ptr || cap <= 0) return;
  size_t n = static_cast<size_t>(byteCount);
  if (static_cast<jlong>(n) > cap) n = static_cast<size_t>(cap);
  volatileZeroBytes(ptr, n);
}

JNIEXPORT jboolean JNICALL
Java_com_keyboardwander_offlineai_NativePcmWipe_nativeScrubShortArray(
    JNIEnv* env, jclass /*clazz*/, jshortArray arr, jint count) {
  if (!arr || count <= 0) return JNI_TRUE;
  jsize len = env->GetArrayLength(arr);
  if (len <= 0) return JNI_TRUE;
  size_t n = static_cast<size_t>(count < len ? count : len);
  jshort* elems = env->GetShortArrayElements(arr, nullptr);
  if (!elems) {
    if (env->ExceptionCheck()) env->ExceptionClear();
    return JNI_FALSE;
  }
  volatileZeroBytes(elems, n * sizeof(jshort));
  env->ReleaseShortArrayElements(arr, elems, 0);
  return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_keyboardwander_offlineai_NativePcmWipe_nativeScrubFloatArray(
    JNIEnv* env, jclass /*clazz*/, jfloatArray arr, jint count) {
  if (!arr || count <= 0) return JNI_TRUE;
  jsize len = env->GetArrayLength(arr);
  if (len <= 0) return JNI_TRUE;
  size_t n = static_cast<size_t>(count < len ? count : len);
  jfloat* elems = env->GetFloatArrayElements(arr, nullptr);
  if (!elems) {
    if (env->ExceptionCheck()) env->ExceptionClear();
    return JNI_FALSE;
  }
  volatileZeroBytes(elems, n * sizeof(jfloat));
  env->ReleaseFloatArrayElements(arr, elems, 0);
  return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_keyboardwander_offlineai_NativePcmWipe_nativePurgeAllocator(
    JNIEnv* /*env*/, jclass /*clazz*/) {
  int ok = 0;
#ifdef M_PURGE_ALL
  ok = mallopt(M_PURGE_ALL, 0);
#endif
#ifdef M_PURGE
  if (!ok) {
    ok = mallopt(M_PURGE, 0);
  }
#endif
  return ok ? JNI_TRUE : JNI_FALSE;
}

}  // extern "C"
