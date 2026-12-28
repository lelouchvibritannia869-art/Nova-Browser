cmake_minimum_required(VERSION 3.22.1)
project(nova_native LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
include(CTest)
option(NOVA_BUILD_BENCHMARKS "Build native-core microbenchmarks" OFF)

include(FetchContent)
set(ADA_TESTING OFF CACHE BOOL "" FORCE)
set(ADA_BENCHMARKS OFF CACHE BOOL "" FORCE)
set(ADA_TOOLS OFF CACHE BOOL "" FORCE)
FetchContent_Declare(
    ada
    GIT_REPOSITORY https://github.com/ada-url/ada.git
    GIT_TAG c30382ee3fd4cb05be2d8302113ef172d60d064f
)
FetchContent_MakeAvailable(ada)

set(ENABLE_TESTING OFF CACHE BOOL "" FORCE)
set(ENABLE_PROGRAMS OFF CACHE BOOL "" FORCE)
set(MBEDTLS_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(MBEDTLS_BUILD_PROGRAMS OFF CACHE BOOL "" FORCE)
set(MBEDTLS_INSTALL OFF CACHE BOOL "" FORCE)
set(MBEDTLS_FATAL_WARNINGS OFF CACHE BOOL "" FORCE)
set(MBEDTLS_AS_SUBPROJECT ON CACHE BOOL "" FORCE)
set(MBEDTLS_TARGET_PREFIX "" CACHE STRING "" FORCE)
FetchContent_Declare(
    mbedtls
    GIT_REPOSITORY https://github.com/Mbed-TLS/mbedtls.git
    GIT_TAG v3.6.2
    GIT_SHALLOW TRUE
    GIT_SUBMODULES framework
    GIT_SUBMODULES_RECURSE TRUE
)
FetchContent_MakeAvailable(mbedtls)

add_library(nova_core_cpp STATIC core/nova_core.cpp)
target_include_directories(nova_core_cpp PUBLIC "${CMAKE_CURRENT_SOURCE_DIR}/include")
target_link_libraries(nova_core_cpp PUBLIC ada::ada tfpsacrypto)
target_include_directories(nova_core_cpp PRIVATE
    ${mbedtls_SOURCE_DIR}/include
    ${mbedtls_SOURCE_DIR}/tf-psa-crypto/include
    ${mbedtls_SOURCE_DIR}/tf-psa-crypto/drivers/builtin/include
)
target_compile_features(nova_core_cpp PUBLIC cxx_std_20)

add_library(nova_native INTERFACE)
target_link_libraries(nova_native INTERFACE nova_core_cpp)
target_include_directories(nova_native INTERFACE "${CMAKE_CURRENT_SOURCE_DIR}/include")

if(BUILD_TESTING AND NOT ANDROID)
    add_executable(nova_core_test tests/nova_core_test.cpp)
    target_link_libraries(nova_core_test PRIVATE nova_core_cpp)
    target_compile_definitions(nova_core_test PRIVATE
        NOVA_NAVIGATION_FIXTURES="${CMAKE_CURRENT_SOURCE_DIR}/tests/fixtures/navigation.tsv"
        NOVA_HANDOFF_FIXTURES="${CMAKE_CURRENT_SOURCE_DIR}/tests/fixtures/handoff.tsv")
    add_test(NAME nova_core_test COMMAND nova_core_test)
endif()

if(NOVA_BUILD_BENCHMARKS AND NOT ANDROID)
    add_executable(nova_core_benchmark benchmarks/nova_core_benchmark.cpp)
    target_link_libraries(nova_core_benchmark PRIVATE nova_core_cpp)
endif()
