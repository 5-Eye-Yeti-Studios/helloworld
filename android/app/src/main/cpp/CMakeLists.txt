cmake_minimum_required(VERSION 3.18.1)
project(foxbox_audio C CXX)

add_library(foxbox_audio SHARED foxbox_audio.c nam.c)
# the amp captures are heavy maths: let the compiler vectorise and reorder it
set_source_files_properties(nam.c PROPERTIES COMPILE_FLAGS "-O3 -ffast-math")
target_link_libraries(foxbox_audio aaudio log m)
# 16 KB page alignment (required by Google Play for apps targeting Android 15+).
target_link_options(foxbox_audio PRIVATE "-Wl,-z,max-page-size=16384")

# ---- Lyrics: whisper.cpp (MIT, the ggml authors), CPU only, for hearing the words in a sung take.
# The one copy of its source in the repo is 5IY Pocket's (pocket/src/main/cpp/whisper.cpp, with its LICENSE).
# 64-bit phones only: 32-bit ones are too slow and too short of memory for it.
# Only Leshy Groove Studio turns it on (-DFOXBOX_WHISPER=ON); Little Eye Yeti, which shares this file, leaves it out.
option(FOXBOX_WHISPER "Build whisper.cpp for the Songbook" OFF)
if(FOXBOX_WHISPER AND (NOT ANDROID_ABI OR ANDROID_ABI STREQUAL "arm64-v8a" OR ANDROID_ABI STREQUAL "x86_64"))
    set(WHISPER_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../pocket/src/main/cpp/whisper.cpp)
    set(CMAKE_CXX_STANDARD 17)
    set(CMAKE_POSITION_INDEPENDENT_CODE ON)
    set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
    set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
    set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
    set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
    set(GGML_CCACHE OFF CACHE BOOL "" FORCE)
    set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
    # (no newer-CPU-only instructions: whisper must run on every 64-bit phone the app installs on)
    add_subdirectory(${WHISPER_DIR}/ggml ggml EXCLUDE_FROM_ALL)
    add_library(foxbox_whisper SHARED
        ${WHISPER_DIR}/src/whisper.cpp
        ${WHISPER_DIR}/src/aneforge/whisper-aneforge.cpp
        whisper_jni.cpp)
    target_include_directories(foxbox_whisper PRIVATE ${WHISPER_DIR}/include ${WHISPER_DIR}/src ${WHISPER_DIR}/ggml/include)
    target_compile_definitions(foxbox_whisper PRIVATE WHISPER_VERSION="1.9.5" NDEBUG)
    # always optimised, even in debug builds: unoptimised ggml is many times slower
    target_compile_options(foxbox_whisper PRIVATE -O3 -fvisibility=hidden)
    target_compile_options(ggml-base PRIVATE -O3)
    target_compile_options(ggml-cpu PRIVATE -O3)
    if(ANDROID)
        target_link_libraries(foxbox_whisper ggml log)
        target_link_options(foxbox_whisper PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,--gc-sections")
    else()
        target_link_libraries(foxbox_whisper ggml)
    endif()
endif()
