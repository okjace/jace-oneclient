// Jace OneClient for Bedrock - shared state between the hook, input and UI code.
// GPL-3.0-or-later. See ../CREDITS.md.
#pragma once
#include <windows.h>
#include <atomic>
#include <string>
#include <vector>

#define JACE_VERSION "0.1.0"

struct ImVec2;

namespace jace {

// One HUD module (FPS, CPS, ...). Position is a fraction of the screen (0..1) so it
// survives resolution changes.
struct ModuleConfig {
  std::string id;
  bool enabled = true;
  float x = 0.01f, y = 0.01f;
  float scale = 1.0f;
};

struct Config {
  int menuKey = VK_RSHIFT;
  float accent[3] = {0.231f, 0.510f, 0.965f};  // #3B82F6
  float panelOpacity = 0.78f;
  float uiScale = 1.0f;
  bool clock24h = false;
  bool clockSeconds = false;
  bool keystrokesShowMouse = true;
  bool keystrokesShowSpace = true;
  bool keystrokesShowCps = true;
  bool fpsShowFrameTime = false;
  // Toggle sprint (the "sprint" module's enabled flag turns the feature on)
  int sprintKey = VK_LCONTROL;        // the game's sprint key (Settings > Keyboard in Minecraft)
  int sprintToggleKey = VK_LCONTROL;  // flips toggle sprint on/off
  int forwardKey = 'W';
  bool sprintShowHud = true;
  bool sprintOnlyInGame = true;       // only while the mouse pointer is hidden (not in menus/chat)
  bool sprintToggled = true;
  std::vector<ModuleConfig> modules;

  ModuleConfig& module(const char* id);
};

Config& config();
void LoadConfig();
void SaveConfig();
std::wstring ConfigPath();
void ResetModules();

// Input (input.cpp)
void StartInputThread();
void StopInputThread();
int LeftCps();
int RightCps();
bool SprintToggled();
void SetSprintToggled(bool on);
bool KeyHeld(int vk);  // only true while the game window is in front
bool GameFocused();
void SetGameWindow(HWND hwnd);
HWND GameWindow();

// UI (ui.cpp)
void UiInit(float dpiScale);  // after ImGui::CreateContext
void UiFrame();               // between ImGui::NewFrame and ImGui::Render
bool UiFontsDirty();          // menu scale changed: rebuild fonts before the next frame
void UiRebuildFonts();
bool MenuOpen();
void SetMenuOpen(bool open);
void SetHudEditor(bool on);

// Hooks (hooks.cpp)
bool InstallHooks();
void RemoveHooks();
const char* RendererName();
void RequestCapture(const wchar_t* path);  // CI: save the next frame as a BMP

// dllmain.cpp
extern HMODULE g_module;
extern std::atomic<bool> g_unloadRequested;
extern std::atomic<long> g_framesDrawn;
std::wstring GameVersion();

}  // namespace jace
