cmake_minimum_required(VERSION 3.22.1)
project(fold4_engine LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(PREBUILT_INC "${CMAKE_CURRENT_SOURCE_DIR}/prebuilt/include")
set(PREBUILT_LIB "${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}")

add_library(llama_prebuilt SHARED IMPORTED)
set_target_properties(llama_prebuilt PROPERTIES
    IMPORTED_LOCATION "${PREBUILT_LIB}/libllama.so"
)

add_library(ggml_prebuilt SHARED IMPORTED)
set_target_properties(ggml_prebuilt PROPERTIES
    IMPORTED_LOCATION "${PREBUILT_LIB}/libggml.so"
)

add_library(ggml_base_prebuilt SHARED IMPORTED)
set_target_properties(ggml_base_prebuilt PROPERTIES
    IMPORTED_LOCATION "${PREBUILT_LIB}/libggml-base.so"
)

add_library(fold4_engine SHARED
    native_engine.cpp
    whisper_jni.cpp
    whisper/whisper.cpp
)

target_compile_definitions(fold4_engine PRIVATE
    WHISPER_VERSION="1.8.0"
)

target_include_directories(fold4_engine PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}"
    "${CMAKE_CURRENT_SOURCE_DIR}/whisper"
    "${PREBUILT_INC}"
)

target_link_libraries(fold4_engine
    llama_prebuilt
    ggml_prebuilt
    ggml_base_prebuilt
    log
    dl
    android
)
