cmake_minimum_required(VERSION 3.22)
project(TelefamDesktop VERSION 1.0.0 LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_AUTOMOC ON)

find_package(Qt6 REQUIRED COMPONENTS Gui Quick QuickControls2 Network)

add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/../core-cpp telefam_core_build)

qt_add_executable(telefam_desktop
    src/main.cpp
    src/TelefamDesktopBridge.cpp
    src/TelefamDesktopBridge.hpp
)

qt_add_qml_module(telefam_desktop
    URI Telefam.Desktop
    VERSION 1.0
    QML_FILES
        qml/Main.qml
        qml/OwnerProfileView.qml
        qml/ContactsView.qml
    RESOURCES
        resources/telefam_icon.png
)

target_link_libraries(telefam_desktop
    PRIVATE
        Qt6::Gui
        Qt6::Quick
        Qt6::QuickControls2
        Qt6::Network
        telefam_core
)
