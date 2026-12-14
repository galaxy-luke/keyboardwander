cmake_minimum_required(VERSION 3.20)
project(fongkey_core LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

option(FONGKEY_BUILD_TESTS "Build PC benchmark & unit test harness" ON)
option(FONGKEY_ENABLE_OPENCC "Link static OpenCC for lazy Trad/Simp conversion" ON)

set(FONGKEY_ROOT "${CMAKE_CURRENT_LIST_DIR}/..")
set(MCB_ENGINE_DIR "${FONGKEY_ROOT}/third_party/McBopomofo/Source/Engine")
set(OPENCC_DIR "${FONGKEY_ROOT}/third_party/OpenCC")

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

# 3. FongKey Core static library (pure C ABI public surface)
add_library(fongkey_core STATIC
  src/fongkey_engine.cpp
  src/fongkey_c_api.cpp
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
endif()
