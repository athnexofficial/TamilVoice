cmake_minimum_required(VERSION 3.22.1)
project(tinyasr_jni C)

add_library(tinyasr STATIC IMPORTED)
set_target_properties(tinyasr PROPERTIES
    IMPORTED_LOCATION ${CMAKE_CURRENT_SOURCE_DIR}/prebuilt/${ANDROID_ABI}/libtinyasr.a
)

add_library(tinyasr_jni SHARED
    tinyasr_jni.c
)

target_include_directories(tinyasr_jni PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}
)

# 16 KB page-size alignment for Android 15+ devices
target_link_options(tinyasr_jni PRIVATE
    "-Wl,-z,max-page-size=16384"
)

find_library(log-lib log)

target_link_libraries(tinyasr_jni
    tinyasr
    m
    dl
    ${log-lib}
)
