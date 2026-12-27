cmake_minimum_required(VERSION 3.22.1)
project("jarvis_whisper_jni" LANGUAGES C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Static libs so libggml*.so does NOT collide with llama.cpp inside the APK.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(WHISPER_SDL2 OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)

set(WHISPER_SRC "${CMAKE_CURRENT_LIST_DIR}/../../../../../thirdparty/whisper.cpp")
add_subdirectory("${WHISPER_SRC}" "${CMAKE_CURRENT_BINARY_DIR}/whisper-build" EXCLUDE_FROM_ALL)

add_library(jarvis_whisper_jni SHARED
    jarvis_whisper_jni.cpp
)

target_include_directories(jarvis_whisper_jni PRIVATE
    "${WHISPER_SRC}/include"
    "${WHISPER_SRC}/ggml/include"
)

target_compile_options(jarvis_whisper_jni PRIVATE -O3 -fvisibility=hidden)

target_link_libraries(jarvis_whisper_jni PRIVATE
    whisper
    android
    log
)
