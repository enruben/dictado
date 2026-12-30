cmake_minimum_required(VERSION 3.22)
project(dictado C)

# TINYASR_LIB and TINYASR_INCLUDE come from app/build.gradle.kts (the cargo build of third_party/tinyasr).
add_library(tinyasr STATIC IMPORTED)
set_target_properties(tinyasr PROPERTIES IMPORTED_LOCATION ${TINYASR_LIB})

add_library(dictado SHARED jni.c)
target_include_directories(dictado PRIVATE ${TINYASR_INCLUDE})
target_link_libraries(dictado tinyasr log m dl)
target_link_options(dictado PRIVATE -Wl,--gc-sections)
