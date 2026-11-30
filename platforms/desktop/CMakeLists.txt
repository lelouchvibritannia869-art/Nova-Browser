cmake_minimum_required(VERSION 3.22)
project(NovaDesktop LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_AUTOMOC ON)

find_package(Qt6 6.5 REQUIRED COMPONENTS Widgets WebEngineWidgets)

add_executable(nova-desktop main.cpp)
target_link_libraries(nova-desktop PRIVATE Qt6::Widgets Qt6::WebEngineWidgets)

include(GNUInstallDirs)
install(TARGETS nova-desktop
    BUNDLE DESTINATION .
    RUNTIME DESTINATION ${CMAKE_INSTALL_BINDIR}
)

qt_generate_deploy_app_script(
    TARGET nova-desktop
    OUTPUT_SCRIPT nova_deploy_script
    NO_UNSUPPORTED_PLATFORM_ERROR
)
install(SCRIPT ${nova_deploy_script})
