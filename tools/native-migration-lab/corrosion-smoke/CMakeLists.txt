cmake_minimum_required(VERSION 3.22)
project(nova_corrosion_smoke LANGUAGES CXX)

include(FetchContent)
FetchContent_Declare(
    Corrosion
    GIT_REPOSITORY https://github.com/corrosion-rs/corrosion.git
    GIT_TAG v0.6.1
    GIT_SHALLOW TRUE
)
FetchContent_MakeAvailable(Corrosion)

corrosion_import_crate(
    MANIFEST_PATH "${CMAKE_CURRENT_LIST_DIR}/../cxx-bridge/Cargo.toml"
)

add_executable(corrosion_smoke main.cpp)
target_compile_features(corrosion_smoke PRIVATE cxx_std_20)
target_link_libraries(corrosion_smoke PRIVATE nova-migration-cxx-smoke)
