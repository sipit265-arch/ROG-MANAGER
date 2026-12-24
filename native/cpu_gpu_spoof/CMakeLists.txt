cmake_minimum_required(VERSION 3.22)
project(rog_cpu_gpu_spoof LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(ZYGISK_INCLUDE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/third_party" CACHE PATH "Directory containing zygisk.hpp")

add_library(rog_cpu_gpu_spoof SHARED
    src/config.cpp
    src/cpu_mount.cpp
    src/device_faker.cpp
    src/gpu_hook.cpp
    src/main.cpp
)

target_include_directories(rog_cpu_gpu_spoof PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/src
    ${ZYGISK_INCLUDE_DIR}
)

target_compile_options(rog_cpu_gpu_spoof PRIVATE -Wall -Wextra -O2 -fvisibility=hidden -fno-exceptions -fno-rtti)
target_link_options(rog_cpu_gpu_spoof PRIVATE -Wl,--exclude-libs,ALL -Wl,--gc-sections)

find_library(LOG_LIB log)
find_library(DL_LIB dl)
target_link_libraries(rog_cpu_gpu_spoof PRIVATE ${LOG_LIB} ${DL_LIB})
