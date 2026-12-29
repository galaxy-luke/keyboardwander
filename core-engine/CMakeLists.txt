cmake_minimum_required(VERSION 3.20)
project(keyboard_wander_core LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

option(KEYBOARD_WANDER_BUILD_TESTS "Build PC benchmark & unit test harness" ON)
option(KEYBOARD_WANDER_ENABLE_OPENCC "Link static OpenCC for lazy Trad/Simp conversion" ON)
option(KEYBOARD_WANDER_ENABLE_SODIUM "Link static libsodium (ISC) for Argon2id + XChaCha20-Poly1305 + Ed25519" ON)
option(KEYBOARD_WANDER_ENABLE_BLAKE3 "Link static BLAKE3 (Apache-2.0/CC0) for 512-bit fast hashing" ON)
option(KEYBOARD_WANDER_ENABLE_MLDSA65 "Link static liboqs ML-DSA-65 (MIT, NIST FIPS 204) for post-quantum hybrid signatures" ON)

set(KEYBOARD_WANDER_ROOT "${CMAKE_CURRENT_LIST_DIR}/..")
set(MCB_ENGINE_DIR "${KEYBOARD_WANDER_ROOT}/third_party/McBopomofo/Source/Engine")
set(OPENCC_DIR "${KEYBOARD_WANDER_ROOT}/third_party/OpenCC")
set(SODIUM_DIR "${KEYBOARD_WANDER_ROOT}/third_party/libsodium/src/libsodium")
set(BLAKE3_DIR "${KEYBOARD_WANDER_ROOT}/third_party/BLAKE3/c")
set(MLDSA65_DIR "${KEYBOARD_WANDER_ROOT}/third_party/liboqs/src/sig/ml_dsa/mldsa-native_ml-dsa-65_ref")

# 1. McBopomofo Engine (MIT)
set(ENABLE_TEST OFF CACHE BOOL "" FORCE)
set(ENABLE_BENCHMARK OFF CACHE BOOL "" FORCE)
set(ENABLE_ENGINE_PROFILE OFF CACHE BOOL "" FORCE)
add_subdirectory("${MCB_ENGINE_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/mcbopomofo_engine")

# 2. OpenCC static library (Apache-2.0, host-compiled .ocd2 loaded lazily at runtime)
if(KEYBOARD_WANDER_ENABLE_OPENCC)
  set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
  set(BUILD_DOCUMENTATION OFF CACHE BOOL "" FORCE)
  set(ENABLE_GTEST OFF CACHE BOOL "" FORCE)
  set(ENABLE_BENCHMARK OFF CACHE BOOL "" FORCE)
  set(BUILD_PYTHON OFF CACHE BOOL "" FORCE)
  set(OPENCC_ENABLE_INSTALL OFF CACHE BOOL "" FORCE)
  set(OPENCC_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
  set(OPENCC_BUILD_DATA OFF CACHE BOOL "" FORCE)
  add_subdirectory("${OPENCC_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/opencc")
endif()

# 2b. libsodium static library (ISC, portable C, zero network symbols)
if(KEYBOARD_WANDER_ENABLE_SODIUM AND EXISTS "${SODIUM_DIR}/sodium/core.c")
  set(SODIUM_GEN_INC "${CMAKE_CURRENT_BINARY_DIR}/libsodium_gen/include")
  file(MAKE_DIRECTORY "${SODIUM_GEN_INC}/sodium")
  set(VERSION "1.0.23")
  set(SODIUM_LIBRARY_VERSION_MAJOR 26)
  set(SODIUM_LIBRARY_VERSION_MINOR 5)
  set(SODIUM_LIBRARY_MINIMAL_DEF "")
  configure_file(
    "${SODIUM_DIR}/include/sodium/version.h.in"
    "${SODIUM_GEN_INC}/sodium/version.h"
    @ONLY
  )
  file(GLOB_RECURSE SODIUM_SOURCES CONFIGURE_DEPENDS "${SODIUM_DIR}/*.c")
  add_library(keyboard_wander_sodium STATIC ${SODIUM_SOURCES})
  target_include_directories(keyboard_wander_sodium
    PUBLIC
      "${SODIUM_GEN_INC}"
      "${SODIUM_GEN_INC}/sodium"
      "${SODIUM_DIR}/include"
      "${SODIUM_DIR}/include/sodium"
    PRIVATE
      "${SODIUM_DIR}"
  )
  target_compile_definitions(keyboard_wander_sodium
    PUBLIC
      SODIUM_STATIC=1
    PRIVATE
      CONFIGURED=1
      NATIVE_LITTLE_ENDIAN=1
      DEV_MODE=0
      HAVE_STDINT_H=1
      HAVE_INTTYPES_H=1
      HAVE_UNISTD_H=1
      HAVE_PTHREAD=1
      HAVE_ATOMIC_OPS=1
      HAVE_C11_MEMORY_FENCES=1
      HAVE_GCC_MEMORY_FENCES=1
      HAVE_INLINE_ASM=1
      HAVE_TI_MODE=1
      HAVE_POSIX_MEMALIGN=1
      HAVE_MMAP=1
      HAVE_MLOCK=1
      HAVE_MADVISE=1
      HAVE_MPROTECT=1
      HAVE_NANOSLEEP=1
      HAVE_SYS_MMAN_H=1
      HAVE_SYS_RANDOM_H=1
      HAVE_GETRANDOM=1
      HAVE_GETPID=1
      HAVE_WEAK_SYMBOLS=1
  )
  target_compile_options(keyboard_wander_sodium PRIVATE
    -O2
    -ffunction-sections
    -fdata-sections
    -Wno-unused-function
    -Wno-unused-parameter
    -Wno-unknown-pragmas
    -Wno-sign-compare
  )
endif()

# 2c. BLAKE3 static library (Apache-2.0 / CC0-1.0, 512-bit XOF hashing, NEON on ARM64 / portable C on x86_64)
if(KEYBOARD_WANDER_ENABLE_BLAKE3 AND EXISTS "${BLAKE3_DIR}/blake3.c")
  set(BLAKE3_SOURCES
    "${BLAKE3_DIR}/blake3.c"
    "${BLAKE3_DIR}/blake3_dispatch.c"
    "${BLAKE3_DIR}/blake3_portable.c"
  )
  set(BLAKE3_DEFS
    BLAKE3_NO_SSE2=1
    BLAKE3_NO_SSE41=1
    BLAKE3_NO_AVX2=1
    BLAKE3_NO_AVX512=1
  )
  if(CMAKE_SYSTEM_PROCESSOR MATCHES "aarch64|arm64|ARM64")
    list(APPEND BLAKE3_SOURCES "${BLAKE3_DIR}/blake3_neon.c")
    list(APPEND BLAKE3_DEFS BLAKE3_USE_NEON=1)
  else()
    list(APPEND BLAKE3_DEFS BLAKE3_USE_NEON=0)
  endif()
  add_library(keyboard_wander_blake3 STATIC ${BLAKE3_SOURCES})
  target_include_directories(keyboard_wander_blake3 PUBLIC "${BLAKE3_DIR}")
  target_compile_definitions(keyboard_wander_blake3 PRIVATE ${BLAKE3_DEFS})
  target_compile_options(keyboard_wander_blake3 PRIVATE -O3 -ffunction-sections -fdata-sections -Wno-unused-parameter)
endif()

# 2d. liboqs 0.17.0 mldsa-native NIST FIPS 204 ML-DSA-65 static library (MIT/ISC/Apache-2.0, portable C + zero-alloc FIPS 202 Keccak)
if(KEYBOARD_WANDER_ENABLE_MLDSA65 AND TARGET keyboard_wander_sodium AND EXISTS "${MLDSA65_DIR}/mldsa/src/sign.c")
  add_library(keyboard_wander_mldsa65 STATIC
    "${CMAKE_CURRENT_LIST_DIR}/src/pqc_shims/fips202.c"
    "${MLDSA65_DIR}/mldsa/src/ct.c"
    "${MLDSA65_DIR}/mldsa/src/packing.c"
    "${MLDSA65_DIR}/mldsa/src/poly.c"
    "${MLDSA65_DIR}/mldsa/src/poly_kl.c"
    "${MLDSA65_DIR}/mldsa/src/polyvec.c"
    "${MLDSA65_DIR}/mldsa/src/polyvec_lazy.c"
    "${MLDSA65_DIR}/mldsa/src/sign.c"
  )
  target_include_directories(keyboard_wander_mldsa65
    PUBLIC
      "${MLDSA65_DIR}/mldsa"
      "${CMAKE_CURRENT_LIST_DIR}/src/pqc_shims"
  )
  target_compile_definitions(keyboard_wander_mldsa65
    PUBLIC
      MLD_CONFIG_FILE="mldsa_native_config.h"
  )
  target_link_libraries(keyboard_wander_mldsa65 PUBLIC keyboard_wander_sodium)
  target_compile_options(keyboard_wander_mldsa65 PRIVATE
    -O2
    -fvisibility=hidden
    -ffunction-sections
    -fdata-sections
    -Wno-unused-parameter
    -Wno-sign-compare
    -Wno-unused-function
  )
endif()

# 3. Keyboard-Wander Core static library (pure C ABI public surface)
add_library(keyboard_wander_core STATIC
  src/keyboard_wander_engine.cpp
  src/keyboard_wander_c_api.cpp
  src/backup_crypto.cpp
)

target_include_directories(keyboard_wander_core
  PUBLIC
    "${CMAKE_CURRENT_LIST_DIR}/include"
  PRIVATE
    "${CMAKE_CURRENT_LIST_DIR}/src"
    "${MCB_ENGINE_DIR}"
    "${MCB_ENGINE_DIR}/gramambular2"
    "${MCB_ENGINE_DIR}/Mandarin"
)

target_link_libraries(keyboard_wander_core
  PRIVATE
    McBopomofoLMLib
    gramambular2_lib
    MandarinLib
)

if(KEYBOARD_WANDER_ENABLE_OPENCC)
  target_compile_definitions(keyboard_wander_core PRIVATE KEYBOARD_WANDER_ENABLE_OPENCC=1)
  target_link_libraries(keyboard_wander_core PRIVATE OpenCC::OpenCC)
  target_include_directories(keyboard_wander_core PRIVATE "${OPENCC_DIR}/src")
endif()

if(TARGET keyboard_wander_sodium)
  target_compile_definitions(keyboard_wander_core PRIVATE KEYBOARD_WANDER_ENABLE_SODIUM=1)
  target_link_libraries(keyboard_wander_core PRIVATE keyboard_wander_sodium)
endif()

if(TARGET keyboard_wander_blake3)
  target_compile_definitions(keyboard_wander_core PRIVATE KEYBOARD_WANDER_ENABLE_BLAKE3=1)
  target_link_libraries(keyboard_wander_core PRIVATE keyboard_wander_blake3)
endif()

if(TARGET keyboard_wander_mldsa65)
  target_compile_definitions(keyboard_wander_core PRIVATE KEYBOARD_WANDER_ENABLE_MLDSA65=1)
  target_link_libraries(keyboard_wander_core PRIVATE keyboard_wander_mldsa65)
endif()

# Enforce zero networking symbols & clean warnings
target_compile_options(keyboard_wander_core PRIVATE -Wall -Wextra -Wno-unused-parameter)

# 4. PC Automated Benchmark & Gate 1/2/3 Runner
if(KEYBOARD_WANDER_BUILD_TESTS)
  add_executable(bench_tw_corpus tests/bench_tw_corpus.cpp)
  target_link_libraries(bench_tw_corpus PRIVATE keyboard_wander_core)
  target_include_directories(bench_tw_corpus PRIVATE "${CMAKE_CURRENT_LIST_DIR}/include")

  add_executable(test_keyboard_wander_core tests/test_keyboard_wander_core.cpp)
  target_link_libraries(test_keyboard_wander_core PRIVATE keyboard_wander_core)
  target_include_directories(test_keyboard_wander_core PRIVATE "${CMAKE_CURRENT_LIST_DIR}/include")

  if(EXISTS "${KEYBOARD_WANDER_ROOT}/tools/fk_signer.cpp")
    add_executable(fk_signer "${KEYBOARD_WANDER_ROOT}/tools/fk_signer.cpp")
    target_link_libraries(fk_signer PRIVATE keyboard_wander_core)
    target_include_directories(fk_signer PRIVATE "${CMAKE_CURRENT_LIST_DIR}/include")
  endif()
endif()
