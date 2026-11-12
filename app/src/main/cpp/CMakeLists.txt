cmake_minimum_required(VERSION 3.22.1)
project("munshi_llama" LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Always optimise: an unoptimised llama.cpp is 10-50x slower than a Release build.
if (NOT CMAKE_BUILD_TYPE)
    set(CMAKE_BUILD_TYPE Release)
endif ()

# llama.cpp source: clone or add as a git submodule at app/src/main/cpp/llama.cpp
set(LLAMA_DIR ${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp)
if (NOT EXISTS ${LLAMA_DIR}/CMakeLists.txt)
    message(FATAL_ERROR "llama.cpp source not found at ${LLAMA_DIR}. Run git submodule update --init --recursive. See SETUP.md.")
endif ()

# Only the core library is needed (no tools, no tests, no curl).
set(BUILD_SHARED_LIBS      OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON     OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS      OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES   OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER     OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL             OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP            OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE         OFF CACHE BOOL "" FORCE)

# Cross-compiled Android binaries must not inherit the build PC's CPU features.
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
if (ANDROID_ABI STREQUAL "x86_64")
    # SSE4.2 is guaranteed by Android's x86-64 ABI; keep its vector kernels.
    set(GGML_SSE42 ON CACHE BOOL "" FORCE)
    # The emulator may expose fewer SIMD extensions than the host CPU.
    foreach(feature AVX AVX2 AVX_VNNI AVX512 AVX512_VBMI AVX512_VNNI AVX512_BF16 FMA F16C BMI2)
        set(GGML_${feature} OFF CACHE BOOL "" FORCE)
    endforeach()
endif()

# Faster on phones with dot-product support (most 2019+ chips). Older phones will crash with SIGILL,
# so it is left off by default. To try it: set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod" CACHE STRING "" FORCE)

add_subdirectory(${LLAMA_DIR} build-llama)

add_library(munshi_llama SHARED llama_bridge.cpp)

if (ANDROID_ABI STREQUAL "x86_64")
    # The pinned CPU backend falls back to scalar K-quant kernels without AVX.
    # These ABI-safe kernels preserve its integer lanes and float summation order.
    target_sources(munshi_llama PRIVATE sse_quant_dot.cpp)
    set_source_files_properties(sse_quant_dot.cpp PROPERTIES COMPILE_OPTIONS "-msse4.2")
    target_include_directories(munshi_llama PRIVATE ${LLAMA_DIR}/ggml/src)
    target_link_options(munshi_llama PRIVATE
        "-Wl,--wrap=ggml_vec_dot_q4_K_q8_K"
        "-Wl,--wrap=ggml_vec_dot_q6_K_q8_K")
endif()

target_include_directories(munshi_llama PRIVATE
        ${LLAMA_DIR}/include
        ${LLAMA_DIR}/ggml/include)

target_link_libraries(munshi_llama PRIVATE llama android log)
