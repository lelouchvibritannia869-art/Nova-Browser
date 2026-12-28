cmake_minimum_required(VERSION 3.22.1)
project(nova_jni LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

# The native core is shared by all Android ABIs. Rust remains in the source
# tree as a parity oracle until all migration gates pass, but is no longer
# linked into this Android native target.
add_subdirectory(
    "${CMAKE_CURRENT_LIST_DIR}/../../../../native"
    "${CMAKE_CURRENT_BINARY_DIR}/nova_native")

add_library(nova_jni SHARED nova_jni.cpp)
target_link_libraries(nova_jni PRIVATE nova_core_cpp log)
