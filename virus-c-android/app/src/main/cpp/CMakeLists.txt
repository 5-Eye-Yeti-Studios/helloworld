cmake_minimum_required(VERSION 3.22)
project(phagevc CXX C)

# The Virus emulation comes from gearmulator (GPLv3): https://github.com/dsp56300/gearmulator
# Only the pieces the Virus A/B/C needs are built.
set(GM ${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/gearmulator/source)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(BUILD_SHARED_LIBS OFF)
set(ASMJIT_STATIC TRUE)
set(ASMJIT_NO_INSTALL TRUE)
set(BUILD_TESTING OFF CACHE BOOL "" FORCE)
set(CMAKE_PROJECT_NAME gearmulator)
if(NOT CMAKE_BUILD_TYPE)
	set(CMAKE_BUILD_TYPE Release)
endif()
set(CMAKE_CXX_FLAGS_RELEASE "${CMAKE_CXX_FLAGS_RELEASE} -O3")
set(CMAKE_C_FLAGS_RELEASE "${CMAKE_C_FLAGS_RELEASE} -O3")
find_package(Threads REQUIRED)

# Android's libc has the realtime functions built in: give "rt" an empty stand-in
add_library(rt INTERFACE)

add_subdirectory(${GM}/3rdparty/libresample libresample EXCLUDE_FROM_ALL)
add_subdirectory(${GM}/cpu/dsp56300/source/asmjit asmjit EXCLUDE_FROM_ALL)
add_subdirectory(${GM}/cpu/dsp56300/source/vtuneSdk vtuneSdk EXCLUDE_FROM_ALL)
add_subdirectory(${GM}/cpu/dsp56300/source/dsp56kBase dsp56kBase EXCLUDE_FROM_ALL)
add_subdirectory(${GM}/cpu/dsp56300/source/dsp56kEmu dsp56kEmu EXCLUDE_FROM_ALL)
add_subdirectory(${GM}/framework/baseLib baseLib EXCLUDE_FROM_ALL)
add_subdirectory(${GM}/framework/synthLib synthLib EXCLUDE_FROM_ALL)
add_subdirectory(${GM}/axel/virusLib virusLib EXCLUDE_FROM_ALL)

add_library(phagevc SHARED vc_jni.cpp)
target_link_libraries(phagevc PRIVATE virusLib aaudio log android)
target_link_options(phagevc PRIVATE "-Wl,--gc-sections")
