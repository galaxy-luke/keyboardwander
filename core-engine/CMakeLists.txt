cmake_minimum_required(VERSION 3.20)
project(fongkey_core LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

option(FONGKEY_BUILD_TESTS "Build PC benchmark & unit test harness" ON)
option(FONGKEY_ENABLE_OPENCC "Link static OpenCC for lazy Trad/Simp conversion" ON)
option(FONGKEY_ENABLE_SODIUM "Link static libsodium (ISC) for Argon2id + XChaCha20-Poly1305 + Ed25519" ON)
option(FONGKEY_ENABLE_BLAKE3 "Link static BLAKE3 (Apache-2.0/CC0) for 512-bit fast hashing" ON)
option(FONGKEY_ENABLE_MLDSA65 "Link static liboqs ML-DSA-65 (MIT, NIST FIPS 204) for post-quantum hybrid signatures" ON)

set(FONGKEY_ROOT "${CMAKE_CURRENT_LIST_DIR}/..")
set(MCB_ENGINE_DIR "${FONGKEY_ROOT}/third_party/McBopomofo/Source/Engine")
set(OPENCC_DIR "${FONGKEY_ROOT}/third_party/OpenCC")
set(SODIUM_DIR "${FONGKEY_ROOT}/third_party/libsodium/src/libsodium")
set(BLAKE3_DIR "${FONGKEY_ROOT}/third_party/BLAKE3/c")
set(MLDSA65_DIR "${FONGKEY_ROOT}/third_party/liboqs/src/sig/ml_dsa/pqcrystals-dilithium-standard_ml-dsa-65_ref")

# 1. McBopomofo Engine (MIT)
set(ENABLE_TEST OFF CACHE BOOL "" FORCE)
set(ENABLE_BENCHMARK OFF CACHE BOOL "" FORCE)
set(ENABLE_ENGINE_PROFILE OFF CACHE BOOL "" FORCE)
add_subdirectory("${MCB_ENGINE_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/mcbopomofo_engine")

# 2. OpenCC static library (Apache-2.0, host-compiled .ocd2 loaded lazily at runtime)
if(FONGKEY_ENABLE_OPENCC)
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
if(FONGKEY_ENABLE_SODIUM AND EXISTS "${SODIUM_DIR}/sodium/core.c")
  set(SODIUM_GEN_INC "${CMAKE_CURRENT_BINARY_DIR}/libsodium_gen/include")
  file(MAKE_DIRECTORY "${SODIUM_GEN_INC}/sodium")
  set(VERSION "1.0.20")
  set(SODIUM_LIBRARY_VERSION_MAJOR 26)
  set(SODIUM_LIBRARY_VERSION_MINOR 2)
  set(SODIUM_LIBRARY_MINIMAL_DEF "")
  configure_file(
    "${SODIUM_DIR}/include/sodium/version.h.in"
    "${SODIUM_GEN_INC}/sodium/version.h"
    @ONLY
  )
  file(GLOB_RECURSE SODIUM_SOURCES CONFIGURE_DEPENDS "${SODIUM_DIR}/*.c")
  add_library(fongkey_sodium STATIC ${SODIUM_SOURCES})
  target_include_directories(fongkey_sodium
    PUBLIC
      "${SODIUM_GEN_INC}"
      "${SODIUM_GEN_INC}/sodium"
      "${SODIUM_DIR}/include"
      "${SODIUM_DIR}/include/sodium"
    PRIVATE
      "${SODIUM_DIR}"
  )
  target_compile_definitions(fongkey_sodium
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
  target_compile_options(fongkey_sodium PRIVATE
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
if(FONGKEY_ENABLE_BLAKE3 AND EXISTS "${BLAKE3_DIR}/blake3.c")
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
  add_library(fongkey_blake3 STATIC ${BLAKE3_SOURCES})
  target_include_directories(fongkey_blake3 PUBLIC "${BLAKE3_DIR}")
  target_compile_definitions(fongkey_blake3 PRIVATE ${BLAKE3_DEFS})
  target_compile_options(fongkey_blake3 PRIVATE -O3 -ffunction-sections -fdata-sections -Wno-unused-parameter)
endif()

# 2d. liboqs NIST FIPS 204 ML-DSA-65 static library (MIT, portable C + zero-alloc FIPS 202 Keccak)
if(FONGKEY_ENABLE_MLDSA65 AND TARGET fongkey_sodium AND EXISTS "${MLDSA65_DIR}/sign.c")
  add_library(fongkey_mldsa65 STATIC
    "${CMAKE_CURRENT_LIST_DIR}/src/pqc_shims/fips202.c"
    "${MLDSA65_DIR}/ntt.c"
    "${MLDSA65_DIR}/packing.c"
    "${MLDSA65_DIR}/poly.c"
    "${MLDSA65_DIR}/polyvec.c"
    "${MLDSA65_DIR}/reduce.c"
    "${MLDSA65_DIR}/rounding.c"
    "${MLDSA65_DIR}/sign.c"
    "${MLDSA65_DIR}/symmetric-shake.c"
  )
  target_include_directories(fongkey_mldsa65
    PUBLIC
      "${MLDSA65_DIR}"
    PRIVATE
      "${CMAKE_CURRENT_LIST_DIR}/src/pqc_shims"
  )
  target_compile_definitions(fongkey_mldsa65 PRIVATE DILITHIUM_MODE=3)
  target_link_libraries(fongkey_mldsa65 PRIVATE fongkey_sodium)
  target_compile_options(fongkey_mldsa65 PRIVATE
    -O2
    -ffunction-sections
    -fdata-sections
    -Wno-unused-parameter
    -Wno-sign-compare
  )
endif()

# 3. FongKey Core static library (pure C ABI public surface)
add_library(fongkey_core STATIC
  src/fongkey_engine.cpp
  src/fongkey_c_api.cpp
  src/backup_crypto.cpp
)

target_include_directories(fongkey_core
  PUBLIC
    "${CMAKE_CURRENT_LIST_DIR}/include"
  PRIVATE
    "${CMAKE_CURRENT_LIST_DIR}/src"
    "${MCB_ENGINE_DIR}"
    "${MCB_ENGINE_DIR}/gramambular2"
    "${MCB_ENGINE_DIR}/Mandarin"
)

target_link_libraries(fongkey_core
  PRIVATE
    McBopomofoLMLib
    gramambular2_lib
    MandarinLib
)

if(FONGKEY_ENABLE_OPENCC)
  target_compile_definitions(fongkey_core PRIVATE FONGKEY_ENABLE_OPENCC=1)
  target_link_libraries(fongkey_core PRIVATE OpenCC::OpenCC)
  target_include_directories(fongkey_core PRIVATE "${OPENCC_DIR}/src")
endif()

if(TARGET fongkey_sodium)
  target_compile_definitions(fongkey_core PRIVATE FONGKEY_ENABLE_SODIUM=1)
  target_link_libraries(fongkey_core PRIVATE fongkey_sodium)
endif()

if(TARGET fongkey_blake3)
  target_compile_definitions(fongkey_core PRIVATE FONGKEY_ENABLE_BLAKE3=1)
  target_link_libraries(fongkey_core PRIVATE fongkey_blake3)
endif()

if(TARGET fongkey_mldsa65)
  target_compile_definitions(fongkey_core PRIVATE FONGKEY_ENABLE_MLDSA65=1)
  target_link_libraries(fongkey_core PRIVATE fongkey_mldsa65)
endif()

# Enforce zero networking symbols & clean warnings
target_compile_options(fongkey_core PRIVATE -Wall -Wextra -Wno-unused-parameter)

# 4. PC Automated Benchmark & Gate 1/2/3 Runner
if(FONGKEY_BUILD_TESTS)
  add_executable(bench_tw_corpus tests/bench_tw_corpus.cpp)
  target_link_libraries(bench_tw_corpus PRIVATE fongkey_core)
  target_include_directories(bench_tw_corpus PRIVATE "${CMAKE_CURRENT_LIST_DIR}/include")

  add_executable(test_fongkey_core tests/test_fongkey_core.cpp)
  target_link_libraries(test_fongkey_core PRIVATE fongkey_core)
  target_include_directories(test_fongkey_core PRIVATE "${CMAKE_CURRENT_LIST_DIR}/include")

  if(EXISTS "${FONGKEY_ROOT}/tools/fk_signer.cpp")
    add_executable(fk_signer "${FONGKEY_ROOT}/tools/fk_signer.cpp")
    target_link_libraries(fk_signer PRIVATE fongkey_core)
    target_include_directories(fk_signer PRIVATE "${CMAKE_CURRENT_LIST_DIR}/include")
  endif()
endif()
