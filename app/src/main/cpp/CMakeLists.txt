cmake_minimum_required(VERSION 3.18)
project(dk4android LANGUAGES CXX)

set(DK4_BUILD_HARNESS OFF CACHE BOOL "" FORCE)
add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/../../../../core ${CMAKE_CURRENT_BINARY_DIR}/core)

add_library(dk4android SHARED
    jni_bridge.cpp
    aaudio_output.cpp
)

target_link_libraries(dk4android PRIVATE
    dk4core
    log
    jnigraphics
    z
    dl
    m
)
