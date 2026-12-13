cmake_minimum_required(VERSION 3.22.1)
project(telefam_core LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

set(TELEFAM_CORE_SOURCES
    src/telefam_sha256.cpp
    src/telefam_phone.cpp
    src/telefam_tamper.cpp
)

if(ANDROID)
    list(APPEND TELEFAM_CORE_SOURCES src/telefam_jni.cpp)
    add_library(telefam_core SHARED ${TELEFAM_CORE_SOURCES})
    target_compile_options(telefam_core PRIVATE -O2 -fvisibility=hidden -fstack-protector-strong -Wall -Wextra)
    target_link_libraries(telefam_core log)
else()
    add_library(telefam_core STATIC ${TELEFAM_CORE_SOURCES})
    target_compile_options(telefam_core PRIVATE -O2 -Wall -Wextra)
endif()

target_include_directories(telefam_core PUBLIC ${CMAKE_CURRENT_SOURCE_DIR}/include)

if(NOT ANDROID AND TELEFAM_BUILD_TESTS)
    enable_testing()
    add_executable(telefam_core_tests tests/telefam_core_test.cpp)
    target_link_libraries(telefam_core_tests PRIVATE telefam_core)
    add_test(NAME telefam_core_tests COMMAND telefam_core_tests)
endif()
