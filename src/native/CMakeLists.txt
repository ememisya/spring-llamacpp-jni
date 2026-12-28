cmake_minimum_required(VERSION 3.14)
project(llama_jni LANGUAGES C CXX)

include(CTest)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(LLAMA_LIBRARY_DIR "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp/build/bin" CACHE PATH "Directory containing the llama.cpp libraries")
option(LLAMA_JNI_EXPECT_METAL "Check Metal backend registration in the native unit tests" OFF)

if (APPLE)
    set(CMAKE_BUILD_RPATH "@loader_path;${LLAMA_LIBRARY_DIR}")
elseif (UNIX)
    set(CMAKE_BUILD_RPATH "$ORIGIN;${LLAMA_LIBRARY_DIR}")
endif()

find_package(JNI REQUIRED)
find_package(Threads REQUIRED)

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
    src/process_memory.cpp
    src/classifier/classifier.cpp
    src/chat/context/context.cpp
    src/chat/sampler/sampler.cpp
    src/chat/messages.cpp
    src/chat/generate.cpp
    src/image/flux.cpp
    src/image/vae.cpp
    src/util/weights.cpp
    src/image/adapter.cpp
    src/image/clip.cpp
    src/image/t5.cpp
    src/util/graph.cpp
    src/tts/audio/pcm.cpp
    src/tts/audio/decoder.cpp
    src/tts/audio/spectrogram.cpp
    src/tts/codec/waveform.cpp
    src/tts/conditioning/speaker.cpp
    src/tts/generation/residual.cpp
    src/tts/generation/transformer.cpp
    src/tts/codec/dac.cpp
    src/tts/codec/mimi.cpp
    src/tts/conditioning/projector.cpp
    src/tts/generation/codebook.cpp
    src/tts/generation/continuous.cpp
    src/tts/generation/flow.cpp
)

target_include_directories(llama_jni PRIVATE
    ${JNI_INCLUDE_DIRS}
    ${CMAKE_CURRENT_SOURCE_DIR}/src
    ${CMAKE_CURRENT_SOURCE_DIR}/src/classifier
    ${CMAKE_SOURCE_DIR}/llama.cpp
    ${CMAKE_SOURCE_DIR}/llama.cpp/include
    ${CMAKE_SOURCE_DIR}/llama.cpp/src
    ${CMAKE_SOURCE_DIR}/llama.cpp/ggml/include
)

target_link_directories(llama_jni PRIVATE
    "${LLAMA_LIBRARY_DIR}"
)

target_link_libraries(llama_jni
    ${JNI_LIBRARIES}
    Threads::Threads
    llama
    ggml
    ggml-base
    ggml-cpu
)

if (WIN32)
    target_link_libraries(llama_jni psapi)
endif()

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
        ${CMAKE_SOURCE_DIR}/llama.cpp/include
        ${CMAKE_SOURCE_DIR}/llama.cpp/src
        ${CMAKE_SOURCE_DIR}/llama.cpp/ggml/include
    )
    target_compile_definitions(llama_jni_native_tests PRIVATE
        TEST_VOCAB_GGUF="${CMAKE_SOURCE_DIR}/llama.cpp/models/ggml-vocab-bert-bge.gguf"
    )
    if (LLAMA_JNI_EXPECT_METAL)
        target_compile_definitions(llama_jni_native_tests PRIVATE TEST_METAL_BACKEND)
    endif()
    target_link_directories(llama_jni_native_tests PRIVATE
        "${LLAMA_LIBRARY_DIR}"
    )
    target_link_libraries(llama_jni_native_tests PRIVATE
        llama_jni
        ${JNI_LIBRARIES}
        llama
        ggml
        ggml-base
    )
    add_test(NAME llama_jni_native_tests COMMAND llama_jni_native_tests)
endif()
