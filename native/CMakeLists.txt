cmake_minimum_required(VERSION 3.22.1)
project(nexus_vulkan_native LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Native ARM64 + Vulkan backend module for NDK builds (arm64-v8a only, zero ARM64EC).
# Note: Requires Android NDK + CMake in the build environment.
add_library(nexus_vulkan SHARED
    nexus_vulkan_mali.cpp
)

find_library(log-lib log)
find_library(android-lib android)
find_library(vulkan-lib vulkan)

target_link_libraries(nexus_vulkan
    ${log-lib}
    ${android-lib}
    ${vulkan-lib}
)
