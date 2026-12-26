# Jace OneClient for Minecraft Bedrock Edition (Windows x64).
# Builds three things:
#   JaceOneClientBedrock.dll  - the overlay that loads into the game
#   JaceInjector.exe          - puts the DLL into a running Minecraft.Windows.exe
#   JaceSmokeTest.exe         - CI check: draws with D3D11 and D3D12 and checks the overlay ran
# Licensed GPL-3.0 like the rest of Jace OneClient (see ../LICENSE and CREDITS.md).
cmake_minimum_required(VERSION 3.24)
project(JaceOneClientBedrock LANGUAGES C CXX)

if(NOT WIN32 OR NOT CMAKE_SIZEOF_VOID_P EQUAL 8)
  message(FATAL_ERROR "Jace OneClient for Bedrock builds only for Windows x64.")
endif()

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
# Static C runtime, so players don't need a Visual C++ redistributable.
set(CMAKE_MSVC_RUNTIME_LIBRARY "MultiThreaded$<$<CONFIG:Debug>:Debug>")

include(FetchContent)
FetchContent_Declare(imgui
  GIT_REPOSITORY https://github.com/ocornut/imgui.git
  GIT_TAG v1.91.9b
  GIT_SHALLOW TRUE)
# MinHook has its own CMakeLists; point SOURCE_SUBDIR at nothing so we only fetch the sources.
FetchContent_Declare(minhook
  GIT_REPOSITORY https://github.com/TsudaKageyu/minhook.git
  GIT_TAG v1.3.4
  GIT_SHALLOW TRUE
  SOURCE_SUBDIR do-not-build)
FetchContent_Declare(json
  URL https://github.com/nlohmann/json/releases/download/v3.11.3/json.tar.xz
  URL_HASH SHA256=d6c65aca6b1ed68e7a182f4757257b107ae403032760ed6ef121c9d55e81757d)
FetchContent_MakeAvailable(imgui minhook json)

# Fonts are built into the DLL as byte arrays, so the DLL is one file.
set(EMBED_DIR ${CMAKE_BINARY_DIR}/embedded)
file(MAKE_DIRECTORY ${EMBED_DIR})
function(embed_file input symbol)
  file(READ ${input} hex HEX)
  string(LENGTH "${hex}" hexlen)
  math(EXPR bytes "${hexlen} / 2")
  string(REGEX REPLACE "([0-9a-f][0-9a-f])" "0x\\1," arr "${hex}")
  file(WRITE ${EMBED_DIR}/${symbol}.h
    "#pragma once\n// Generated from ${input}\nalignas(4) static const unsigned char ${symbol}[${bytes}] = {${arr}};\n")
endfunction()
embed_file(${CMAKE_CURRENT_SOURCE_DIR}/assets/fonts/Outfit-Regular.ttf font_outfit_regular)
embed_file(${CMAKE_CURRENT_SOURCE_DIR}/assets/fonts/Outfit-SemiBold.ttf font_outfit_semibold)

add_library(jace_imgui STATIC
  ${imgui_SOURCE_DIR}/imgui.cpp
  ${imgui_SOURCE_DIR}/imgui_draw.cpp
  ${imgui_SOURCE_DIR}/imgui_tables.cpp
  ${imgui_SOURCE_DIR}/imgui_widgets.cpp
  ${imgui_SOURCE_DIR}/backends/imgui_impl_win32.cpp
  ${imgui_SOURCE_DIR}/backends/imgui_impl_dx11.cpp)
target_include_directories(jace_imgui PUBLIC ${imgui_SOURCE_DIR} ${imgui_SOURCE_DIR}/backends)
target_compile_definitions(jace_imgui PUBLIC IMGUI_DISABLE_OBSOLETE_FUNCTIONS UNICODE _UNICODE)

add_library(jace_minhook STATIC
  ${minhook_SOURCE_DIR}/src/buffer.c
  ${minhook_SOURCE_DIR}/src/hook.c
  ${minhook_SOURCE_DIR}/src/trampoline.c
  ${minhook_SOURCE_DIR}/src/hde/hde64.c)
target_include_directories(jace_minhook PUBLIC ${minhook_SOURCE_DIR}/include)

add_library(JaceOneClientBedrock SHARED
  src/dllmain.cpp
  src/hooks.cpp
  src/ui.cpp
  src/config.cpp
  src/input.cpp
  src/version.rc)
target_include_directories(JaceOneClientBedrock PRIVATE src ${EMBED_DIR})
target_compile_definitions(JaceOneClientBedrock PRIVATE UNICODE _UNICODE WIN32_LEAN_AND_MEAN NOMINMAX)
target_compile_options(JaceOneClientBedrock PRIVATE /W4 /permissive- /utf-8)
target_link_libraries(JaceOneClientBedrock PRIVATE jace_imgui jace_minhook nlohmann_json::nlohmann_json
  d3d11 d3d12 dxgi version winmm ole32 shell32)

add_executable(JaceInjector injector/injector.cpp src/version.rc)
target_compile_definitions(JaceInjector PRIVATE UNICODE _UNICODE WIN32_LEAN_AND_MEAN NOMINMAX)
target_compile_options(JaceInjector PRIVATE /W4 /permissive- /utf-8)
target_link_libraries(JaceInjector PRIVATE advapi32 shell32)

add_executable(JaceSmokeTest tests/smoke.cpp)
target_compile_definitions(JaceSmokeTest PRIVATE UNICODE _UNICODE WIN32_LEAN_AND_MEAN NOMINMAX)
target_compile_options(JaceSmokeTest PRIVATE /W4 /permissive- /utf-8)
target_link_libraries(JaceSmokeTest PRIVATE d3d11 d3d12 dxgi)
