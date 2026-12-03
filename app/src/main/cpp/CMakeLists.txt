cmake_minimum_required(VERSION 3.22.1)
project(labu_audio LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

add_library(
    labu_audio
    SHARED
    AudioDsp.cpp
    LabuAudioEngine.cpp
    NativeBridge.cpp
)

target_include_directories(
    labu_audio
    PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}
)

find_library(log-lib log)
find_library(android-lib android)

target_link_libraries(
    labu_audio
    ${log-lib}
    ${android-lib}
)
