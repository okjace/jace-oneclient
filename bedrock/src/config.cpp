// Settings: saved as JaceOneClient.json next to the DLL (or in %LOCALAPPDATA%\JaceOneClient
// if that folder can't be written). GPL-3.0-or-later.
#include "state.h"

#include <shlobj.h>

#include <filesystem>
#include <iterator>
#include <fstream>
#include <nlohmann/json.hpp>

namespace fs = std::filesystem;
using nlohmann::json;

namespace jace {

static Config g_config;
Config& config() { return g_config; }

ModuleConfig& Config::module(const char* id) {
  for (auto& m : modules)
    if (m.id == id) return m;
  modules.push_back(ModuleConfig{id});
  return modules.back();
}

void ResetModules() {
  auto& c = g_config;
  c.modules.clear();
  c.modules.push_back({"fps", true, 0.010f, 0.015f, 1.0f});
  c.modules.push_back({"cps", true, 0.010f, 0.065f, 1.0f});
  c.modules.push_back({"clock", true, 0.880f, 0.015f, 1.0f});
  c.modules.push_back({"keystrokes", true, 0.010f, 0.700f, 1.0f});
  c.modules.push_back({"session", false, 0.880f, 0.065f, 1.0f});
  c.modules.push_back({"sprint", false, 0.010f, 0.115f, 1.0f});
}

static fs::path DllFolder() {
  wchar_t buf[MAX_PATH * 2] = {};
  GetModuleFileNameW(g_module, buf, static_cast<DWORD>(std::size(buf)));
  return fs::path(buf).parent_path();
}

static fs::path FallbackFolder() {
  PWSTR p = nullptr;
  fs::path out;
  if (SUCCEEDED(SHGetKnownFolderPath(FOLDERID_LocalAppData, 0, nullptr, &p))) out = fs::path(p) / L"JaceOneClient";
  CoTaskMemFree(p);
  return out;
}

static fs::path g_path;

std::wstring ConfigPath() {
  if (g_path.empty()) {
    fs::path beside = DllFolder() / L"JaceOneClient.json";
    // Use the file next to the DLL if it exists or the folder takes a new file.
    std::error_code ec;
    if (fs::exists(beside, ec)) {
      g_path = beside;
    } else {
      std::ofstream probe(beside, std::ios::app);
      if (probe.good()) {
        probe.close();
        fs::remove(beside, ec);
        g_path = beside;
      } else {
        fs::path fb = FallbackFolder();
        fs::create_directories(fb, ec);
        g_path = fb / L"JaceOneClient.json";
      }
    }
  }
  return g_path.wstring();
}

template <typename T>
static void Get(const json& j, const char* key, T& out) {
  auto it = j.find(key);
  if (it == j.end()) return;
  try {
    out = it->get<T>();
  } catch (...) {
  }
}

void LoadConfig() {
  ResetModules();
  std::ifstream f{fs::path(ConfigPath())};
  if (!f.good()) return;
  json j = json::parse(f, nullptr, false);
  if (j.is_discarded() || !j.is_object()) return;
  auto& c = g_config;
  Get(j, "menuKey", c.menuKey);
  Get(j, "panelOpacity", c.panelOpacity);
  Get(j, "uiScale", c.uiScale);
  Get(j, "clock24h", c.clock24h);
  Get(j, "clockSeconds", c.clockSeconds);
  Get(j, "keystrokesShowMouse", c.keystrokesShowMouse);
  Get(j, "keystrokesShowSpace", c.keystrokesShowSpace);
  Get(j, "keystrokesShowCps", c.keystrokesShowCps);
  Get(j, "fpsShowFrameTime", c.fpsShowFrameTime);
  Get(j, "sprintKey", c.sprintKey);
  Get(j, "sprintToggleKey", c.sprintToggleKey);
  Get(j, "forwardKey", c.forwardKey);
  Get(j, "sprintShowHud", c.sprintShowHud);
  Get(j, "sprintOnlyInGame", c.sprintOnlyInGame);
  Get(j, "sprintToggled", c.sprintToggled);
  if (auto a = j.find("accent"); a != j.end() && a->is_array() && a->size() == 3)
    for (int i = 0; i < 3; i++)
      if ((*a)[i].is_number()) c.accent[i] = (*a)[i].get<float>();
  if (auto m = j.find("modules"); m != j.end() && m->is_object()) {
    for (auto& [id, v] : m->items()) {
      if (!v.is_object()) continue;
      auto& mc = c.module(id.c_str());
      Get(v, "enabled", mc.enabled);
      Get(v, "x", mc.x);
      Get(v, "y", mc.y);
      Get(v, "scale", mc.scale);
    }
  }
  if (c.menuKey <= 0 || c.menuKey > 0xFE) c.menuKey = VK_RSHIFT;
  if (c.sprintKey <= 0 || c.sprintKey > 0xFE) c.sprintKey = VK_LCONTROL;
  if (c.sprintToggleKey <= 0 || c.sprintToggleKey > 0xFE) c.sprintToggleKey = VK_LCONTROL;
  if (c.forwardKey <= 0 || c.forwardKey > 0xFE) c.forwardKey = 'W';
  SetSprintToggled(c.sprintToggled);
  if (c.uiScale < 0.5f || c.uiScale > 2.5f) c.uiScale = 1.0f;
}

void SaveConfig() {
  const auto& c = g_config;
  json j;
  j["menuKey"] = c.menuKey;
  j["accent"] = {c.accent[0], c.accent[1], c.accent[2]};
  j["panelOpacity"] = c.panelOpacity;
  j["uiScale"] = c.uiScale;
  j["clock24h"] = c.clock24h;
  j["clockSeconds"] = c.clockSeconds;
  j["keystrokesShowMouse"] = c.keystrokesShowMouse;
  j["keystrokesShowSpace"] = c.keystrokesShowSpace;
  j["keystrokesShowCps"] = c.keystrokesShowCps;
  j["fpsShowFrameTime"] = c.fpsShowFrameTime;
  j["sprintKey"] = c.sprintKey;
  j["sprintToggleKey"] = c.sprintToggleKey;
  j["forwardKey"] = c.forwardKey;
  j["sprintShowHud"] = c.sprintShowHud;
  j["sprintOnlyInGame"] = c.sprintOnlyInGame;
  j["sprintToggled"] = SprintToggled();
  json mods = json::object();
  for (auto& m : c.modules) mods[m.id] = {{"enabled", m.enabled}, {"x", m.x}, {"y", m.y}, {"scale", m.scale}};
  j["modules"] = mods;
  // Write to a temp file then swap it in, so a crash mid-write can't wipe the settings.
  fs::path path(ConfigPath());
  fs::path tmp = path;
  tmp += L".tmp";
  {
    std::ofstream f(tmp, std::ios::trunc);
    if (!f.good()) return;
    f << j.dump(2);
  }
  MoveFileExW(tmp.c_str(), path.c_str(), MOVEFILE_REPLACE_EXISTING);
}

}  // namespace jace
