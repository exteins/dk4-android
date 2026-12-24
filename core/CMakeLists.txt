cmake_minimum_required(VERSION 3.18)
project(dk4core LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

add_library(dk4core STATIC
    src/memory.cpp
    src/x86_cpu.cpp
    src/pe_loader.cpp
    src/win32_env.cpp
    src/win32_kernel.cpp
    src/win32_user.cpp
    src/win32_gdi_ddraw.cpp
    src/win32_audio.cpp
    src/audio_mixer.cpp
    src/cp949_table.cpp
    src/font_renderer.cpp
    src/png_writer.cpp
    src/runner.cpp
    src/remaster.cpp
    src/savestate.cpp
)

target_include_directories(dk4core PUBLIC
    ${CMAKE_CURRENT_SOURCE_DIR}/include
)

if(ANDROID)
    target_link_libraries(dk4core PUBLIC z m)
else()
    find_package(ZLIB REQUIRED)
    target_link_libraries(dk4core PUBLIC ZLIB::ZLIB m)
endif()

if(CMAKE_BUILD_TYPE STREQUAL "Release")
    target_compile_options(dk4core PRIVATE -O3)
else()
    target_compile_options(dk4core PRIVATE -O2 -g)
endif()

option(DK4_BUILD_HARNESS "Build Linux CLI test harness" ON)
if(DK4_BUILD_HARNESS AND NOT ANDROID)
    add_executable(dk4_harness
        ${CMAKE_CURRENT_SOURCE_DIR}/../tools/harness_main.cpp
    )
    target_link_libraries(dk4_harness PRIVATE dk4core)
    if(CMAKE_BUILD_TYPE STREQUAL "Release")
        target_compile_options(dk4_harness PRIVATE -O3)
    else()
        target_compile_options(dk4_harness PRIVATE -O2 -g)
    endif()
endif()
