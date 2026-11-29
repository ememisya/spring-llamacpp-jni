cmake_minimum_required(VERSION 3.10)
project(llama_jni LANGUAGES C CXX)

include(CTest)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

find_package(JNI REQUIRED)

# ---------------------------------------------------------------------------
# WIN32 dllpath helper
# ---------------------------------------------------------------------------
if (WIN32)
    add_library(dllpath SHARED src/dllpath.cpp)

    target_include_directories(dllpath PRIVATE ${JNI_INCLUDE_DIRS})

    set_target_properties(dllpath PROPERTIES
        OUTPUT_NAME "dllpath"
    )
endif()

# ---------------------------------------------------------------------------
# llama_jni library (isolated includes)
# ---------------------------------------------------------------------------
add_library(llama_jni SHARED
    src/llama_jni.cpp
    src/classifier/classifier.cpp
    src/chat/context/context.cpp
    src/chat/sampler/sampler.cpp
    src/chat/messages.cpp
    src/chat/generate.cpp
    src/tts/codebook.cpp
    src/tts/codec.cpp
)

target_include_directories(llama_jni PRIVATE
    ${JNI_INCLUDE_DIRS}
    ${CMAKE_CURRENT_SOURCE_DIR}/src
    ${CMAKE_CURRENT_SOURCE_DIR}/src/classifier
    ${CMAKE_CURRENT_SOURCE_DIR}/src/tts
    ${CMAKE_SOURCE_DIR}/llama.cpp
    ${CMAKE_SOURCE_DIR}/llama.cpp/include
    ${CMAKE_SOURCE_DIR}/llama.cpp/src
    ${CMAKE_SOURCE_DIR}/llama.cpp/ggml/include
)

target_link_directories(llama_jni PRIVATE
    ${CMAKE_SOURCE_DIR}/llama.cpp/build/bin
)

target_link_libraries(llama_jni
    ${JNI_LIBRARIES}
    llama
)

set_target_properties(llama_jni PROPERTIES
    BUILD_RPATH "${CMAKE_SOURCE_DIR}/llama.cpp/build/bin"
)

# ---------------------------------------------------------------------------
# Native unit tests
# ---------------------------------------------------------------------------
if (BUILD_TESTING)
    add_executable(llama_jni_native_tests
        tests/native_tests.cpp
    )
    target_include_directories(llama_jni_native_tests PRIVATE
        ${JNI_INCLUDE_DIRS}
        ${CMAKE_CURRENT_SOURCE_DIR}/src
        ${CMAKE_CURRENT_SOURCE_DIR}/src/classifier
        ${CMAKE_CURRENT_SOURCE_DIR}/src/tts
        ${CMAKE_SOURCE_DIR}/llama.cpp/include
        ${CMAKE_SOURCE_DIR}/llama.cpp/src
        ${CMAKE_SOURCE_DIR}/llama.cpp/ggml/include
    )
    target_compile_definitions(llama_jni_native_tests PRIVATE
        TEST_VOCAB_GGUF="${CMAKE_SOURCE_DIR}/llama.cpp/models/ggml-vocab-bert-bge.gguf"
    )
    target_link_directories(llama_jni_native_tests PRIVATE
        ${CMAKE_SOURCE_DIR}/llama.cpp/build/bin
    )
    target_link_libraries(llama_jni_native_tests PRIVATE
        llama_jni
        ${JNI_LIBRARIES}
        llama
    )
    set_target_properties(llama_jni_native_tests PROPERTIES
        BUILD_RPATH "$ORIGIN;${CMAKE_SOURCE_DIR}/llama.cpp/build/bin"
    )
    add_test(NAME llama_jni_native_tests COMMAND llama_jni_native_tests)
endif()

# ---------------------------------------------------------------------------
# Maven output path
# ---------------------------------------------------------------------------
set(MAVEN_TARGET_CLASSES_DIR "${CMAKE_SOURCE_DIR}/../../target/classes")
