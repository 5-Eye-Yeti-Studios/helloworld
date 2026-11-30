# whisper.cpp (MIT) built into 5IY Pocket: speech to words with their times, for lip sync, on the phone itself
# (no Termux, no server). The model file (a whisper.cpp ggml-….bin) is downloaded or chosen in the app.
cmake_minimum_required(VERSION 3.22)
project(pocket_whisper C CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
# always optimised, even in debug builds: unoptimised ggml is many times slower
add_compile_options(-O3)
add_compile_definitions(NDEBUG)

set(WHISPER_DIR ${CMAKE_CURRENT_SOURCE_DIR}/whisper.cpp)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
if (ANDROID_ABI STREQUAL "arm64-v8a")
    # fp16 and dot-product instructions: much faster on phones from the last several years
    set(GGML_CPU_ARM_ARCH "armv8.2-a+fp16+dotprod" CACHE STRING "" FORCE)
endif()
add_subdirectory(${WHISPER_DIR}/ggml ggml)

add_library(pocket_whisper SHARED
    ${WHISPER_DIR}/src/whisper.cpp
    ${WHISPER_DIR}/src/aneforge/whisper-aneforge.cpp
    whisper_jni.cpp)
target_include_directories(pocket_whisper PRIVATE ${WHISPER_DIR}/include ${WHISPER_DIR}/src ${WHISPER_DIR}/ggml/include)
target_compile_definitions(pocket_whisper PRIVATE WHISPER_VERSION="1.9.5")
target_compile_options(pocket_whisper PRIVATE -O3 -fvisibility=hidden)
if (ANDROID)
    target_link_libraries(pocket_whisper ggml log android)
else()
    target_link_libraries(pocket_whisper ggml)
endif()
