cmake_minimum_required(VERSION 3.18)
project(rog_device_faker_zygisk LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

add_library(rog_device_faker_zygisk SHARED
    src/main.cpp
    src/device_faker.cpp
)

target_include_directories(rog_device_faker_zygisk PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/src
    ${CMAKE_CURRENT_SOURCE_DIR}/third_party
)

target_compile_options(rog_device_faker_zygisk PRIVATE -Wall -Wextra -O2 -fvisibility=hidden -fno-exceptions -fno-rtti)
target_link_options(rog_device_faker_zygisk PRIVATE -Wl,--exclude-libs,ALL -Wl,--gc-sections)

find_library(LOG_LIB log)
target_link_libraries(rog_device_faker_zygisk PRIVATE ${LOG_LIB})
