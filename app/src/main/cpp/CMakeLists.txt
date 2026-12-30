cmake_minimum_required(VERSION 3.22.1)
project(nova_jni LANGUAGES CXX)
set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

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

add_library(nova_core STATIC IMPORTED)
set_target_properties(nova_core PROPERTIES IMPORTED_LOCATION "${RUST_ARCHIVE}")

# Blood is an optional runtime-loaded library. Do not link it into nova_jni:
# a missing or unloadable Blood library must never prevent the browser JNI
# library from loading on any ABI. The Blood cdylib is packaged separately
# under jniLibs/arm64-v8a by the Blood APK workflow.
add_library(nova_jni SHARED nova_jni.cpp)
target_link_libraries(nova_jni PRIVATE nova_core log dl)
