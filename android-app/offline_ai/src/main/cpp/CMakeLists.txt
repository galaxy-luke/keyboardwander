cmake_minimum_required(VERSION 3.20)
project(keyboard_wander_pcm_wipe LANGUAGES C CXX)

add_library(keyboard_wander_pcm_wipe SHARED pcm_wipe.cpp)
target_compile_options(keyboard_wander_pcm_wipe PRIVATE -O2 -fvisibility=hidden)
target_link_options(keyboard_wander_pcm_wipe PRIVATE -Wl,-z,max-page-size=16384)

add_library(keyboard_wander_tinyasr SHARED tinyasr_jni.cpp)
target_include_directories(keyboard_wander_tinyasr PRIVATE "${TINYASR_INCLUDE_DIR}")
target_link_libraries(keyboard_wander_tinyasr PRIVATE "${TINYASR_RUST_LIB_DIR}/${ANDROID_ABI}/libtinyasr.a" log m)
target_compile_options(keyboard_wander_tinyasr PRIVATE -O2 -fvisibility=hidden -ffunction-sections -fdata-sections)
target_link_options(keyboard_wander_tinyasr PRIVATE -Wl,-z,max-page-size=16384 -Wl,--gc-sections -Wl,--exclude-libs,ALL)
