cmake_minimum_required(VERSION 3.20)
project(fongkey_pcm_wipe LANGUAGES C CXX)

add_library(fongkey_pcm_wipe SHARED pcm_wipe.cpp)
target_compile_options(fongkey_pcm_wipe PRIVATE -O2 -fvisibility=hidden)
target_link_options(fongkey_pcm_wipe PRIVATE -Wl,-z,max-page-size=16384)
