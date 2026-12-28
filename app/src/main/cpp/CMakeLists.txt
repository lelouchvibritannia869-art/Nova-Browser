cmake_minimum_required(VERSION 3.22.1)
project(nova_jni LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

# Build the C++20 candidate for every Android ABI, but do not link it into
# the shipping JNI library until differential and ABI verification passes.
add_subdirectory(
    "${CMAKE_CURRENT_LIST_DIR}/../../../../native"
    "${CMAKE_CURRENT_BINARY_DIR}/nova_native")

set(RUST_TARGET_DIR "${CMAKE_CURRENT_LIST_DIR}/../../../../target")
if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(ANDROID_LLVM_TRIPLE "aarch64-linux-android")
elseif(ANDROID_ABI STREQUAL "armeabi-v7a")
    set(ANDROID_LLVM_TRIPLE "armv7-linux-androideabi")
elseif(ANDROID_ABI STREQUAL "x86_64")
    set(ANDROID_LLVM_TRIPLE "x86_64-linux-android")
else()
    message(FATAL_ERROR "Unsupported Nova Rust target ABI: ${ANDROID_ABI}")
endif()

set(RUST_ARCHIVE "${RUST_TARGET_DIR}/${ANDROID_LLVM_TRIPLE}/release/libnova_core.a")
if(NOT EXISTS "${RUST_ARCHIVE}")
    message(FATAL_ERROR "Rust core archive missing: ${RUST_ARCHIVE}. Build nova-core for ${ANDROID_ABI} before Gradle.")
endif()

add_library(nova_core_rust STATIC IMPORTED)
set_target_properties(nova_core_rust PROPERTIES IMPORTED_LOCATION "${RUST_ARCHIVE}")

add_library(nova_jni SHARED nova_jni.cpp)
target_link_libraries(nova_jni PRIVATE nova_core_rust log)
