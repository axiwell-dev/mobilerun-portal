cmake_minimum_required(VERSION 3.22)
project(fiona_llama)

# llama.cpp est récupéré au premier build (FetchContent) plutôt que vendored :
# le fork reste léger et fusionnable. ÉPINGLER un tag précis après la première
# compilation réussie (remplacer "master" par le tag validé, ex. bNNNN), car
# les API mtmd évoluent vite. Licence llama.cpp : MIT.
include(FetchContent)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
FetchContent_Declare(
    llama_cpp
    GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
    GIT_TAG master # TODO(fiona): épingler le tag validé au premier build NDK
)
FetchContent_MakeAvailable(llama_cpp)

add_library(fiona_llama SHARED llama_bridge.cpp)
target_compile_features(fiona_llama PRIVATE cxx_std_17)
target_link_libraries(fiona_llama PRIVATE llama mtmd android log)
