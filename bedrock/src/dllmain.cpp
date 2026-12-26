// Jace OneClient for Minecraft Bedrock Edition - DLL entry point.
// Copyright (C) 2026 Jace OneClient contributors. GPL-3.0-or-later; see ../LICENSE.
#include "state.h"

#include <iterator>
#include <string>
#include <vector>

namespace jace {

HMODULE g_module = nullptr;
std::atomic<bool> g_unloadRequested{false};
std::atomic<long> g_framesDrawn{0};
static std::atomic<bool> g_ready{false};

std::wstring GameVersion() {
  wchar_t exe[MAX_PATH * 2] = {};
  GetModuleFileNameW(nullptr, exe, static_cast<DWORD>(std::size(exe)));
  DWORD handle = 0, size = GetFileVersionInfoSizeW(exe, &handle);
  if (!size) return L"unknown";
  std::vector<unsigned char> data(size);
  if (!GetFileVersionInfoW(exe, 0, size, data.data())) return L"unknown";
  VS_FIXEDFILEINFO* info = nullptr;
  UINT len = 0;
  if (!VerQueryValueW(data.data(), L"\\", reinterpret_cast<void**>(&info), &len) || !info) return L"unknown";
  return std::to_wstring(HIWORD(info->dwFileVersionMS)) + L"." + std::to_wstring(LOWORD(info->dwFileVersionMS)) +
         L"." + std::to_wstring(HIWORD(info->dwFileVersionLS)) + L"." + std::to_wstring(LOWORD(info->dwFileVersionLS));
}

static DWORD WINAPI MainThread(LPVOID) {
  LoadConfig();
  StartInputThread();
  if (!InstallHooks()) {
    StopInputThread();
    MessageBoxW(nullptr, L"Jace OneClient couldn't hook the game's graphics (DirectX).", L"Jace OneClient",
                MB_OK | MB_ICONWARNING);
    FreeLibraryAndExitThread(g_module, 1);
  }
  g_ready = true;
  while (!g_unloadRequested) Sleep(100);
  SaveConfig();
  RemoveHooks();
  StopInputThread();
  g_ready = false;
  FreeLibraryAndExitThread(g_module, 0);
}

}  // namespace jace

// Small exports used by the CI smoke test (and handy for anyone scripting the loader).
extern "C" __declspec(dllexport) int JaceReady() { return jace::g_ready ? 1 : 0; }
extern "C" __declspec(dllexport) long JaceFramesDrawn() { return jace::g_framesDrawn; }
extern "C" __declspec(dllexport) const char* JaceRenderer() { return jace::RendererName(); }
extern "C" __declspec(dllexport) void JaceTestOpen(int what) {
  jace::SetMenuOpen(what == 1);
  jace::SetHudEditor(what == 2);
}
extern "C" __declspec(dllexport) void JaceTestCapture(const wchar_t* bmpPath) { jace::RequestCapture(bmpPath); }

BOOL APIENTRY DllMain(HMODULE module, DWORD reason, LPVOID) {
  if (reason == DLL_PROCESS_ATTACH) {
    jace::g_module = module;
    DisableThreadLibraryCalls(module);
    if (HANDLE t = CreateThread(nullptr, 0, jace::MainThread, nullptr, 0, nullptr)) CloseHandle(t);
  }
  return TRUE;
}
