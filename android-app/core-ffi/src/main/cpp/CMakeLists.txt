cmake_minimum_required(VERSION 3.20)
project(fongkey_jni LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Pull in the shared cross-platform core-engine static library (zero Android leakage inside core-engine)
set(FONGKEY_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(FONGKEY_ENABLE_OPENCC ON CACHE BOOL "" FORCE)
add_subdirectory(
  "${CMAKE_CURRENT_LIST_DIR}/../../../../../core-engine"
  "${CMAKE_CURRENT_BINARY_DIR}/fongkey_core_build"
)

add_library(fongkey_jni SHARED
  fongkey_jni.cpp
)

target_link_libraries(fongkey_jni
  PRIVATE
    fongkey_core
    log
)

# Android 15 16KB ELF page alignment + strip hidden symbols + GC unused sections
target_compile_options(fongkey_jni PRIVATE -O2 -fvisibility=hidden -ffunction-sections -fdata-sections)
target_link_options(fongkey_jni PRIVATE
  -Wl,-z,max-page-size=16384
  -Wl,--gc-sections
)
