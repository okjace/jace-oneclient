// The Jace OneClient look: dark slate glass panels, a blue accent, rounded pill controls and
// the Outfit font. Draws the HUD modules, the mod menu and the HUD editor. GPL-3.0-or-later.
#include "state.h"

#include <imgui.h>
#include <imgui_internal.h>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <iterator>
#include <cstdio>
#include <string>

#include "font_outfit_regular.h"
#include "font_outfit_semibold.h"

namespace jace {

static std::atomic<bool> g_menu{false}, g_editor{false};
bool MenuOpen() { return g_menu || g_editor; }
void SetMenuOpen(bool open) {
  g_menu = open;
  if (open) g_editor = false;
}
void SetHudEditor(bool on) {
  g_editor = on;
  if (on) g_menu = false;
}

static float g_dpi = 1.0f;
static bool g_fontsDirty = false;
static ImFont *fBody, *fBold, *fTitle, *fSmall, *fHud;
static const auto g_start = std::chrono::steady_clock::now();
static int g_tab = 0;
static bool g_binding = false;
static int* g_bindTarget = nullptr;  // which key setting is waiting for a key press
static bool g_prevKeys[256];
static float g_pendingScale = 1.0f;

// ---- colours ----
static ImVec4 Slate(int shade, float a = 1.0f) {
  switch (shade) {
    case 950: return {0.008f, 0.024f, 0.090f, a};
    case 900: return {0.059f, 0.090f, 0.165f, a};
    case 800: return {0.118f, 0.161f, 0.231f, a};
    case 700: return {0.200f, 0.255f, 0.333f, a};
    case 600: return {0.278f, 0.333f, 0.412f, a};
    case 400: return {0.580f, 0.639f, 0.722f, a};
    case 300: return {0.796f, 0.835f, 0.882f, a};
    default: return {0.945f, 0.961f, 0.976f, a};  // 100
  }
}
static ImVec4 Accent(float a = 1.0f, float lighten = 0.0f) {
  auto& c = config().accent;
  return {c[0] + (1 - c[0]) * lighten, c[1] + (1 - c[1]) * lighten, c[2] + (1 - c[2]) * lighten, a};
}
static ImU32 U32(const ImVec4& v) { return ImGui::ColorConvertFloat4ToU32(v); }
static float Scale() { return g_dpi * config().uiScale; }

// ---- fonts & style ----
static ImFont* AddFont(const unsigned char* data, size_t size, float px) {
  ImFontConfig cfg;
  cfg.FontDataOwnedByAtlas = false;
  cfg.OversampleH = 2;
  cfg.OversampleV = 2;
  return ImGui::GetIO().Fonts->AddFontFromMemoryTTF(const_cast<unsigned char*>(data), static_cast<int>(size), px,
                                                     &cfg);
}

static void BuildFontsAndStyle() {
  float s = Scale();
  ImGuiIO& io = ImGui::GetIO();
  io.Fonts->Clear();
  fBody = AddFont(font_outfit_regular, sizeof(font_outfit_regular), 17.0f * s);
  fBold = AddFont(font_outfit_semibold, sizeof(font_outfit_semibold), 17.0f * s);
  fTitle = AddFont(font_outfit_semibold, sizeof(font_outfit_semibold), 24.0f * s);
  fSmall = AddFont(font_outfit_regular, sizeof(font_outfit_regular), 14.0f * s);
  fHud = AddFont(font_outfit_semibold, sizeof(font_outfit_semibold), 22.0f * g_dpi * 1.5f);  // scaled down when drawn
  io.FontDefault = fBody;

  ImGuiStyle& st = ImGui::GetStyle();
  st = ImGuiStyle();
  st.WindowRounding = 18;
  st.ChildRounding = 14;
  st.FrameRounding = 10;
  st.PopupRounding = 12;
  st.GrabRounding = 99;
  st.ScrollbarRounding = 99;
  st.TabRounding = 99;
  st.WindowBorderSize = 1;
  st.ChildBorderSize = 1;
  st.FrameBorderSize = 0;
  st.WindowPadding = {18, 16};
  st.FramePadding = {12, 7};
  st.ItemSpacing = {10, 10};
  st.ItemInnerSpacing = {8, 6};
  st.ScrollbarSize = 10;
  st.GrabMinSize = 14;
  st.AntiAliasedFill = st.AntiAliasedLines = true;
  st.ScaleAllSizes(s);

  ImVec4* c = st.Colors;
  c[ImGuiCol_Text] = Slate(100);
  c[ImGuiCol_TextDisabled] = Slate(400);
  c[ImGuiCol_WindowBg] = Slate(900, 0.94f);
  c[ImGuiCol_ChildBg] = {0, 0, 0, 0};
  c[ImGuiCol_PopupBg] = Slate(900, 0.98f);
  c[ImGuiCol_Border] = {1, 1, 1, 0.07f};
  c[ImGuiCol_FrameBg] = Slate(800, 0.9f);
  c[ImGuiCol_FrameBgHovered] = Slate(700, 0.9f);
  c[ImGuiCol_FrameBgActive] = Slate(700, 1.0f);
  c[ImGuiCol_ScrollbarBg] = {0, 0, 0, 0};
  c[ImGuiCol_ScrollbarGrab] = Slate(700);
  c[ImGuiCol_ScrollbarGrabHovered] = Slate(600);
  c[ImGuiCol_ScrollbarGrabActive] = Slate(400);
  c[ImGuiCol_Separator] = {1, 1, 1, 0.07f};
  c[ImGuiCol_PlotHistogram] = Accent();
  c[ImGuiCol_ModalWindowDimBg] = Slate(950, 0.5f);
}

static void RefreshAccentColours() {
  ImVec4* c = ImGui::GetStyle().Colors;
  c[ImGuiCol_CheckMark] = Accent();
  c[ImGuiCol_SliderGrab] = Accent(1, 0.15f);
  c[ImGuiCol_SliderGrabActive] = Accent(1, 0.3f);
  c[ImGuiCol_Button] = Accent();
  c[ImGuiCol_ButtonHovered] = Accent(1, 0.15f);
  c[ImGuiCol_ButtonActive] = Accent(1, 0.3f);
  c[ImGuiCol_Header] = Accent(0.25f);
  c[ImGuiCol_HeaderHovered] = Accent(0.35f);
  c[ImGuiCol_HeaderActive] = Accent(0.45f);
  c[ImGuiCol_TextSelectedBg] = Accent(0.35f);
  c[ImGuiCol_NavCursor] = Accent();
}

void UiInit(float dpiScale) {
  g_dpi = dpiScale > 0.5f ? dpiScale : 1.0f;
  g_pendingScale = config().uiScale;
  BuildFontsAndStyle();
}

bool UiFontsDirty() { return g_fontsDirty; }
void UiRebuildFonts() {
  g_fontsDirty = false;
  BuildFontsAndStyle();
}

// ---- small widgets ----
static float Anim(ImGuiID id, float target, float speed = 14.0f) {
  ImGuiStorage* st = ImGui::GetStateStorage();
  float v = st->GetFloat(id, target);
  v += (target - v) * std::min(1.0f, ImGui::GetIO().DeltaTime * speed);
  if (std::fabs(target - v) < 0.001f) v = target;
  st->SetFloat(id, v);
  return v;
}

static ImVec4 Lerp(const ImVec4& a, const ImVec4& b, float t) {
  return {a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t, a.w + (b.w - a.w) * t};
}

// A pill switch. Returns true when flipped.
static bool Toggle(const char* id, bool* v) {
  float s = Scale();
  ImVec2 size{44 * s, 24 * s};
  ImVec2 p = ImGui::GetCursorScreenPos();
  bool clicked = ImGui::InvisibleButton(id, size);
  if (clicked) *v = !*v;
  float t = Anim(ImGui::GetItemID(), *v ? 1.0f : 0.0f);
  ImDrawList* dl = ImGui::GetWindowDrawList();
  ImVec4 off = ImGui::IsItemHovered() ? Slate(600) : Slate(700);
  dl->AddRectFilled(p, {p.x + size.x, p.y + size.y}, U32(Lerp(off, Accent(), t)), size.y / 2);
  float r = size.y / 2 - 3 * s;
  float cx = p.x + size.y / 2 + t * (size.x - size.y);
  dl->AddCircleFilled({cx, p.y + size.y / 2}, r, IM_COL32(255, 255, 255, 255), 24);
  return clicked;
}

static bool PillButton(const char* label, bool primary = true, float width = 0) {
  float s = Scale();
  ImGui::PushFont(fBold);
  ImVec2 ts = ImGui::CalcTextSize(label, nullptr, true);
  ImVec2 size{width > 0 ? width : ts.x + 34 * s, ts.y + 16 * s};
  ImGui::PushStyleVar(ImGuiStyleVar_FrameRounding, size.y / 2);
  if (!primary) {
    ImGui::PushStyleColor(ImGuiCol_Button, Slate(800));
    ImGui::PushStyleColor(ImGuiCol_ButtonHovered, Slate(700));
    ImGui::PushStyleColor(ImGuiCol_ButtonActive, Slate(600));
  }
  bool r = ImGui::Button(label, size);
  if (!primary) ImGui::PopStyleColor(3);
  ImGui::PopStyleVar();
  ImGui::PopFont();
  return r;
}

static bool DangerButton(const char* label) {
  ImGui::PushStyleColor(ImGuiCol_Button, ImVec4(0.86f, 0.15f, 0.15f, 0.85f));
  ImGui::PushStyleColor(ImGuiCol_ButtonHovered, ImVec4(0.94f, 0.27f, 0.27f, 0.95f));
  ImGui::PushStyleColor(ImGuiCol_ButtonActive, ImVec4(0.73f, 0.11f, 0.11f, 1.0f));
  bool r = false;
  {
    float s = Scale();
    ImGui::PushFont(fBold);
    ImVec2 ts = ImGui::CalcTextSize(label, nullptr, true);
    ImVec2 size{ts.x + 34 * s, ts.y + 16 * s};
    ImGui::PushStyleVar(ImGuiStyleVar_FrameRounding, size.y / 2);
    r = ImGui::Button(label, size);
    ImGui::PopStyleVar();
    ImGui::PopFont();
  }
  ImGui::PopStyleColor(3);
  return r;
}

static void Muted(const char* text) {
  ImGui::PushFont(fSmall);
  ImGui::PushStyleColor(ImGuiCol_Text, Slate(400));
  ImGui::TextWrapped("%s", text);
  ImGui::PopStyleColor();
  ImGui::PopFont();
}

static void Heading(const char* text) {
  ImGui::PushFont(fTitle);
  ImGui::TextUnformatted(text);
  ImGui::PopFont();
}

// A row: label (+ hint) on the left, a switch on the right.
static bool ToggleRow(const char* label, const char* hint, bool* v) {
  ImGui::PushID(label);
  float s = Scale();
  float right = ImGui::GetCursorPosX() + ImGui::GetContentRegionAvail().x;
  ImGui::BeginGroup();
  ImGui::TextUnformatted(label);
  if (hint) {
    ImGui::SameLine();
    ImGui::PushFont(fSmall);
    ImGui::PushStyleColor(ImGuiCol_Text, Slate(400));
    ImGui::SetCursorPosY(ImGui::GetCursorPosY() + 2 * s);
    ImGui::TextUnformatted(hint);
    ImGui::PopStyleColor();
    ImGui::PopFont();
  }
  ImGui::EndGroup();
  ImGui::SameLine(right - 44 * s);
  bool r = Toggle("##t", v);
  ImGui::PopID();
  return r;
}

static void BeginCard(const char* id) {
  ImGui::PushStyleColor(ImGuiCol_ChildBg, Slate(800, 0.55f));
  ImGui::PushStyleVar(ImGuiStyleVar_WindowPadding, ImVec2(16 * Scale(), 14 * Scale()));
  ImGui::BeginChild(id, ImVec2(0, 0),
                    ImGuiChildFlags_Borders | ImGuiChildFlags_AutoResizeY | ImGuiChildFlags_AlwaysUseWindowPadding);
}
static void EndCard() {
  ImGui::EndChild();
  ImGui::PopStyleVar();
  ImGui::PopStyleColor();
}

static bool SliderPct(const char* label, float* v, float lo, float hi, const char* fmt) {
  float s = Scale();
  ImGui::TextUnformatted(label);
  ImGui::SetNextItemWidth(-FLT_MIN);
  ImGui::PushStyleVar(ImGuiStyleVar_FrameRounding, 99);
  ImGui::PushStyleVar(ImGuiStyleVar_FramePadding, ImVec2(10 * s, 4 * s));
  bool r = ImGui::SliderFloat((std::string("##") + label).c_str(), v, lo, hi, fmt);
  ImGui::PopStyleVar(2);
  return r;
}

// ---- key names ----
static std::string KeyName(int vk) {
  switch (vk) {
    case VK_RSHIFT: return "Right Shift";
    case VK_LSHIFT: return "Left Shift";
    case VK_RCONTROL: return "Right Ctrl";
    case VK_LCONTROL: return "Left Ctrl";
    case VK_RMENU: return "Right Alt";
    case VK_LMENU: return "Left Alt";
    case VK_INSERT: return "Insert";
    case VK_DELETE: return "Delete";
    case VK_HOME: return "Home";
    case VK_END: return "End";
    case VK_PRIOR: return "Page Up";
    case VK_NEXT: return "Page Down";
    case VK_XBUTTON1: return "Mouse 4";
    case VK_XBUTTON2: return "Mouse 5";
  }
  char buf[64] = {};
  UINT sc = MapVirtualKeyA(vk, MAPVK_VK_TO_VSC);
  if (sc && GetKeyNameTextA(static_cast<LONG>(sc << 16), buf, sizeof buf) > 0) return buf;
  snprintf(buf, sizeof buf, "Key %d", vk);
  return buf;
}

// ---- HUD modules ----
struct ModuleInfo {
  const char* id;
  const char* name;
  const char* desc;
};
static const ModuleInfo kModules[] = {
    {"fps", "FPS", "Frames per second the game is drawing."},
    {"cps", "CPS", "Clicks per second, left and right."},
    {"keystrokes", "Keystrokes", "Shows W A S D, mouse buttons and space as you press them."},
    {"clock", "Clock", "The time on your computer."},
    {"session", "Session timer", "How long this game session has been running."},
    {"sprint", "Toggle sprint", "Keeps you sprinting while you walk forward, without holding the sprint key."},
};

static std::string ClockText() {
  SYSTEMTIME t;
  GetLocalTime(&t);
  char buf[32];
  auto& c = config();
  if (c.clock24h) {
    if (c.clockSeconds) snprintf(buf, sizeof buf, "%02d:%02d:%02d", t.wHour, t.wMinute, t.wSecond);
    else snprintf(buf, sizeof buf, "%02d:%02d", t.wHour, t.wMinute);
  } else {
    int h = t.wHour % 12 == 0 ? 12 : t.wHour % 12;
    const char* ap = t.wHour < 12 ? "AM" : "PM";
    if (c.clockSeconds) snprintf(buf, sizeof buf, "%d:%02d:%02d %s", h, t.wMinute, t.wSecond, ap);
    else snprintf(buf, sizeof buf, "%d:%02d %s", h, t.wMinute, ap);
  }
  return buf;
}

static std::string SessionText() {
  auto secs = std::chrono::duration_cast<std::chrono::seconds>(std::chrono::steady_clock::now() - g_start).count();
  char buf[32];
  snprintf(buf, sizeof buf, "%lld:%02lld:%02lld", secs / 3600, (secs / 60) % 60, secs % 60);
  return buf;
}

// Value + unit, e.g. "144" "FPS".
static void ModuleText(const char* id, std::string& value, std::string& unit) {
  std::string sid = id;
  char buf[48];
  if (sid == "fps") {
    float fr = ImGui::GetIO().Framerate;
    if (config().fpsShowFrameTime) snprintf(buf, sizeof buf, "%.0f  %.1f ms", fr, fr > 0 ? 1000.0f / fr : 0.0f);
    else snprintf(buf, sizeof buf, "%.0f", fr);
    value = buf;
    unit = "FPS";
  } else if (sid == "cps") {
    snprintf(buf, sizeof buf, "%d | %d", LeftCps(), RightCps());
    value = buf;
    unit = "CPS";
  } else if (sid == "clock") {
    value = ClockText();
    unit = "";
  } else if (sid == "sprint") {
    value = SprintToggled() ? "Toggled" : "Off";
    unit = "Sprint";
  } else if (sid == "session") {
    value = SessionText();
    unit = "Played";
  }
}

static void Panel(ImDrawList* dl, ImVec2 a, ImVec2 b, float s, float alphaMul = 1.0f) {
  dl->AddRectFilled(a, b, U32(Slate(900, config().panelOpacity * alphaMul)), 10 * s);
  dl->AddRect(a, b, IM_COL32(255, 255, 255, (int)(18 * alphaMul)), 10 * s, 0, 1.0f);
}

static ImVec2 TextSize(ImFont* f, float px, const char* t) { return f->CalcTextSizeA(px, FLT_MAX, 0, t); }

static ImVec2 KeystrokesSize(float s) {
  const float k = 46 * s, g = 5 * s;
  float w = 3 * k + 2 * g;
  float h = 2 * k + g;
  if (config().keystrokesShowMouse) h += g + k * (config().keystrokesShowCps ? 0.9f : 0.7f);
  if (config().keystrokesShowSpace) h += g + k * 0.45f;
  return {w, h};
}

static void DrawKeystrokes(ImDrawList* dl, ImVec2 o, float s) {
  const float k = 46 * s, g = 5 * s, r = 9 * s;
  auto key = [&](const char* label, const char* sub, bool down, ImVec2 a, ImVec2 b, ImGuiID id) {
    float t = Anim(id, down ? 1.0f : 0.0f, 22.0f);
    dl->AddRectFilled(a, b, U32(Lerp(Slate(900, config().panelOpacity), Accent(0.92f), t)), r);
    dl->AddRect(a, b, IM_COL32(255, 255, 255, 18), r);
    float px = (sub ? 15.0f : 18.0f) * s;
    ImVec2 ts = TextSize(fHud, px, label);
    ImVec4 tc = Lerp(Slate(100), ImVec4(1, 1, 1, 1), t);
    float cy = sub ? a.y + (b.y - a.y) * 0.36f : (a.y + b.y) / 2;
    dl->AddText(fHud, px, {(a.x + b.x - ts.x) / 2, cy - ts.y / 2}, U32(tc), label);
    if (sub) {
      float spx = 12.0f * s;
      ImVec2 ss = TextSize(fHud, spx, sub);
      dl->AddText(fHud, spx, {(a.x + b.x - ss.x) / 2, a.y + (b.y - a.y) * 0.72f - ss.y / 2},
                  U32(Lerp(Slate(400), ImVec4(1, 1, 1, 0.85f), t)), sub);
    }
  };
  ImGuiID base = ImGui::GetID("##keystrokes");
  auto at = [&](float col, float row) { return ImVec2(o.x + col * (k + g), o.y + row); };
  ImVec2 w0 = at(1, 0);
  key("W", nullptr, KeyHeld('W'), w0, {w0.x + k, w0.y + k}, base + 1);
  float y1 = k + g;
  const char* asd[] = {"A", "S", "D"};
  for (int i = 0; i < 3; i++) {
    ImVec2 a = at((float)i, y1);
    key(asd[i], nullptr, KeyHeld(asd[i][0]), a, {a.x + k, a.y + k}, base + 2 + i);
  }
  float y = y1 + k + g;
  float fullW = 3 * k + 2 * g;
  if (config().keystrokesShowMouse) {
    float mh = k * (config().keystrokesShowCps ? 0.9f : 0.7f);
    float mw = (fullW - g) / 2;
    char l[16], rr[16];
    snprintf(l, sizeof l, "%d CPS", LeftCps());
    snprintf(rr, sizeof rr, "%d CPS", RightCps());
    bool show = config().keystrokesShowCps;
    key("LMB", show ? l : nullptr, KeyHeld(VK_LBUTTON) && !MenuOpen(), {o.x, o.y + y}, {o.x + mw, o.y + y + mh},
        base + 6);
    key("RMB", show ? rr : nullptr, KeyHeld(VK_RBUTTON) && !MenuOpen(), {o.x + mw + g, o.y + y},
        {o.x + fullW, o.y + y + mh}, base + 7);
    y += mh + g;
  }
  if (config().keystrokesShowSpace) {
    float sh = k * 0.45f;
    ImVec2 a{o.x, o.y + y}, b{o.x + fullW, o.y + y + sh};
    float t = Anim(base + 8, KeyHeld(VK_SPACE) ? 1.0f : 0.0f, 22.0f);
    dl->AddRectFilled(a, b, U32(Lerp(Slate(900, config().panelOpacity), Accent(0.92f), t)), r);
    dl->AddRect(a, b, IM_COL32(255, 255, 255, 18), r);
    float bar = fullW * 0.28f, cy = (a.y + b.y) / 2;
    dl->AddLine({(a.x + b.x - bar) / 2, cy}, {(a.x + b.x + bar) / 2, cy}, U32(Lerp(Slate(300), ImVec4(1, 1, 1, 1), t)),
                2.5f * s);
  }
}

static ImVec2 ModuleSize(const ModuleConfig& m, float s) {
  if (m.id == "keystrokes") return KeystrokesSize(s);
  std::string v, u;
  ModuleText(m.id.c_str(), v, u);
  float px = 18.0f * s;
  ImVec2 vs = TextSize(fHud, px, v.c_str());
  float w = vs.x;
  if (!u.empty()) w += 6 * s + TextSize(fHud, px * 0.78f, u.c_str()).x;
  return {w + 24 * s, vs.y + 14 * s};
}

static void DrawModule(ImDrawList* dl, const ModuleConfig& m, ImVec2 o, float s) {
  if (m.id == "keystrokes") {
    DrawKeystrokes(dl, o, s);
    return;
  }
  ImVec2 size = ModuleSize(m, s);
  Panel(dl, o, {o.x + size.x, o.y + size.y}, s);
  std::string v, u;
  ModuleText(m.id.c_str(), v, u);
  float px = 18.0f * s;
  ImVec2 vs = TextSize(fHud, px, v.c_str());
  float x = o.x + 12 * s, cy = o.y + size.y / 2;
  dl->AddText(fHud, px, {x, cy - vs.y / 2}, U32(Slate(100)), v.c_str());
  if (!u.empty()) {
    float upx = px * 0.78f;
    ImVec2 us = TextSize(fHud, upx, u.c_str());
    dl->AddText(fHud, upx, {x + vs.x + 6 * s, cy - us.y / 2 + 1 * s}, U32(Accent(1, 0.25f)), u.c_str());
  }
}

static float ModuleScale(const ModuleConfig& m) { return g_dpi * config().uiScale * m.scale; }

static ImVec2 ModulePos(const ModuleConfig& m, ImVec2 size) {
  ImVec2 ds = ImGui::GetIO().DisplaySize;
  float x = std::clamp(m.x * ds.x, 0.0f, std::max(0.0f, ds.x - size.x));
  float y = std::clamp(m.y * ds.y, 0.0f, std::max(0.0f, ds.y - size.y));
  return {std::floor(x), std::floor(y)};
}

static bool OnHud(const ModuleConfig& m) {
  return m.enabled && (m.id != "sprint" || config().sprintShowHud);
}

static void DrawHud() {
  ImDrawList* dl = ImGui::GetBackgroundDrawList();
  for (auto& m : config().modules) {
    if (!OnHud(m)) continue;
    float s = ModuleScale(m);
    ImVec2 size = ModuleSize(m, s);
    DrawModule(dl, m, ModulePos(m, size), s);
  }
}

// ---- HUD editor ----
static void DrawHudEditorGrid() {
  ImVec2 ds = ImGui::GetIO().DisplaySize;
  float s = Scale();
  ImDrawList* bg = ImGui::GetBackgroundDrawList();
  // Light grid so it is obvious the editor is on.
  bg->AddRectFilled({0, 0}, ds, U32(Slate(950, 0.35f)));
  float step = 40 * s;
  for (float x = step; x < ds.x; x += step) bg->AddLine({x, 0}, {x, ds.y}, IM_COL32(255, 255, 255, 8));
  for (float y = step; y < ds.y; y += step) bg->AddLine({0, y}, {ds.x, y}, IM_COL32(255, 255, 255, 8));
  bg->AddLine({ds.x / 2, 0}, {ds.x / 2, ds.y}, U32(Accent(0.25f)));
  bg->AddLine({0, ds.y / 2}, {ds.x, ds.y / 2}, U32(Accent(0.25f)));
}

static void DrawHudEditor() {
  ImGuiIO& io = ImGui::GetIO();
  ImVec2 ds = io.DisplaySize;
  float s = Scale();

  ImGui::SetNextWindowPos({0, 0});
  ImGui::SetNextWindowSize(ds);
  ImGui::PushStyleVar(ImGuiStyleVar_WindowPadding, ImVec2(0, 0));
  ImGui::Begin("##hud-editor", nullptr,
               ImGuiWindowFlags_NoDecoration | ImGuiWindowFlags_NoBackground | ImGuiWindowFlags_NoMove |
                   ImGuiWindowFlags_NoSavedSettings | ImGuiWindowFlags_NoBringToFrontOnFocus |
                   ImGuiWindowFlags_NoFocusOnAppearing);
  ImDrawList* fg = ImGui::GetWindowDrawList();
  for (auto& m : config().modules) {
    if (!OnHud(m)) continue;
    float ms = ModuleScale(m);
    ImVec2 size = ModuleSize(m, ms);
    ImVec2 p = ModulePos(m, size);
    ImGui::SetCursorScreenPos(p);
    ImGui::PushID(m.id.c_str());
    ImGui::InvisibleButton("##drag", size);
    bool hovered = ImGui::IsItemHovered(), active = ImGui::IsItemActive();
    if (active && ImGui::IsMouseDragging(ImGuiMouseButton_Left, 0.0f)) {
      ImVec2 np{p.x + io.MouseDelta.x, p.y + io.MouseDelta.y};
      const float snap = 8 * s;
      if (std::fabs(np.x) < snap) np.x = 0;
      if (std::fabs(np.y) < snap) np.y = 0;
      if (std::fabs(np.x + size.x - ds.x) < snap) np.x = ds.x - size.x;
      if (std::fabs(np.y + size.y - ds.y) < snap) np.y = ds.y - size.y;
      if (std::fabs(np.x + size.x / 2 - ds.x / 2) < snap) np.x = ds.x / 2 - size.x / 2;
      m.x = ds.x > 0 ? np.x / ds.x : 0;
      m.y = ds.y > 0 ? np.y / ds.y : 0;
    }
    if (hovered && io.MouseWheel != 0) m.scale = std::clamp(m.scale + io.MouseWheel * 0.05f, 0.5f, 2.5f);
    float pad = 4 * s;
    fg->AddRect({p.x - pad, p.y - pad}, {p.x + size.x + pad, p.y + size.y + pad},
                U32(Accent(active ? 1.0f : hovered ? 0.85f : 0.5f)), 12 * s, 0, (active ? 2.0f : 1.5f) * s);
    if (hovered || active) {
      std::string tag = m.id;
      for (auto& mi : kModules)
        if (m.id == mi.id) tag = mi.name;
      char buf[64];
      snprintf(buf, sizeof buf, "%s  %d%%", tag.c_str(), (int)std::lround(m.scale * 100));
      ImVec2 ts = TextSize(fSmall, fSmall->FontSize, buf);
      ImVec2 ta{p.x - pad, p.y - pad - ts.y - 10 * s};
      if (ta.y < 0) ta.y = p.y + size.y + pad + 4 * s;
      fg->AddRectFilled(ta, {ta.x + ts.x + 16 * s, ta.y + ts.y + 6 * s}, U32(Accent()), 99);
      fg->AddText(fSmall, fSmall->FontSize, {ta.x + 8 * s, ta.y + 3 * s}, IM_COL32_WHITE, buf);
    }
    ImGui::PopID();
  }
  ImGui::End();
  ImGui::PopStyleVar();

  // Toolbar
  ImGui::SetNextWindowPos({ds.x / 2, 24 * s}, ImGuiCond_Always, {0.5f, 0});
  // ImGui makes a window at least as tall as its rounding, so round to exactly half the height.
  ImGui::PushStyleVar(ImGuiStyleVar_WindowRounding, (fBold->FontSize + 16 * s + 20 * s) / 2);
  ImGui::PushStyleVar(ImGuiStyleVar_WindowPadding, ImVec2(18 * s, 10 * s));
  ImGui::Begin("##hud-toolbar", nullptr,
               ImGuiWindowFlags_NoDecoration | ImGuiWindowFlags_AlwaysAutoResize | ImGuiWindowFlags_NoMove |
                   ImGuiWindowFlags_NoSavedSettings);
  ImGui::AlignTextToFramePadding();
  ImGui::PushFont(fBold);
  ImGui::TextUnformatted("HUD editor");
  ImGui::PopFont();
  ImGui::SameLine();
  ImGui::PushStyleColor(ImGuiCol_Text, Slate(400));
  ImGui::TextUnformatted("Drag to move  \xC2\xB7  Scroll to resize");
  ImGui::PopStyleColor();
  ImGui::SameLine();
  if (PillButton("Reset", false)) {
    auto saved = config().modules;
    ResetModules();
    for (auto& m : config().modules)
      for (auto& o : saved)
        if (o.id == m.id) m.enabled = o.enabled;
  }
  ImGui::SameLine();
  if (PillButton("Done")) {
    SetHudEditor(false);
    SaveConfig();
  }
  ImGui::End();
  ImGui::PopStyleVar(2);
}

static void StartBinding(int* target) {
  g_binding = true;
  g_bindTarget = target;
  for (int vk = 0; vk < 256; vk++) g_prevKeys[vk] = (GetAsyncKeyState(vk) & 0x8000) != 0;
}

// "Label ............ [Key]" - click the pill, then press a key.
static void KeyRow(const char* label, int* key) {
  float s = Scale();
  ImGui::PushID(label);
  float right = ImGui::GetCursorPosX() + ImGui::GetContentRegionAvail().x;
  ImGui::AlignTextToFramePadding();
  ImGui::TextUnformatted(label);
  bool waiting = g_binding && g_bindTarget == key;
  std::string text = (waiting ? std::string("Press a key...") : KeyName(*key)) + "##bind";
  float bw = 150 * s;
  ImGui::SameLine(right - bw);
  if (PillButton(text.c_str(), waiting, bw)) StartBinding(key);
  ImGui::PopID();
}

// ---- menu pages ----
static void PageMods() {
  Heading("Mods");
  Muted("Everything here is drawn on top of the game and only on your screen. Nothing changes how the game plays.");
  ImGui::Spacing();
  auto& c = config();
  for (auto& mi : kModules) {
    auto& m = c.module(mi.id);
    ImGui::PushID(mi.id);
    BeginCard("##card");
    float s = Scale();
    float right = ImGui::GetCursorPosX() + ImGui::GetContentRegionAvail().x;
    ImGui::BeginGroup();
    ImGui::PushFont(fBold);
    ImGui::TextUnformatted(mi.name);
    ImGui::PopFont();
    ImGui::PushFont(fSmall);
    ImGui::PushStyleColor(ImGuiCol_Text, Slate(400));
    ImGui::TextUnformatted(mi.desc);
    ImGui::PopStyleColor();
    ImGui::PopFont();
    ImGui::EndGroup();
    ImGui::SameLine(right - 44 * s);
    ImGui::SetCursorPosY(ImGui::GetCursorPosY() + 6 * s);
    if (Toggle("##on", &m.enabled)) SaveConfig();
    if (m.enabled) {
      std::string id = mi.id;
      bool changed = false;
      if (id == "fps") changed |= ToggleRow("Frame time", "ms per frame", &c.fpsShowFrameTime);
      if (id == "sprint") {
        bool on = SprintToggled();
        if (ToggleRow("Sprinting now", "or press the toggle key in the game", &on)) {
          SetSprintToggled(on);
          changed = true;
        }
        changed |= ToggleRow("Show on HUD", nullptr, &c.sprintShowHud);
        changed |= ToggleRow("Only while playing", "not in menus or chat", &c.sprintOnlyInGame);
        KeyRow("Toggle key", &c.sprintToggleKey);
        KeyRow("Game's sprint key", &c.sprintKey);
        KeyRow("Walk forward key", &c.forwardKey);
        Muted("Set the last two to match Minecraft's own keyboard controls (Left Ctrl and W at first).");
      }
      if (id == "clock") {
        changed |= ToggleRow("24-hour", nullptr, &c.clock24h);
        changed |= ToggleRow("Seconds", nullptr, &c.clockSeconds);
      }
      if (id == "keystrokes") {
        changed |= ToggleRow("Mouse buttons", nullptr, &c.keystrokesShowMouse);
        changed |= ToggleRow("Clicks per second", "under the mouse buttons", &c.keystrokesShowCps);
        changed |= ToggleRow("Space bar", nullptr, &c.keystrokesShowSpace);
      }
      if (changed) SaveConfig();
    }
    EndCard();
    ImGui::PopID();
  }
}

static void PageHud() {
  Heading("HUD");
  Muted("Move and resize the modules on your screen. Positions are saved for every screen size.");
  ImGui::Spacing();
  if (PillButton("Edit HUD layout")) SetHudEditor(true);
  ImGui::SameLine();
  if (PillButton("Reset positions", false)) {
    auto saved = config().modules;
    ResetModules();
    for (auto& m : config().modules)
      for (auto& o : saved)
        if (o.id == m.id) m.enabled = o.enabled;
    SaveConfig();
  }
  ImGui::Spacing();
  BeginCard("##sizes");
  ImGui::PushFont(fBold);
  ImGui::TextUnformatted("Module size");
  ImGui::PopFont();
  for (auto& mi : kModules) {
    auto& m = config().module(mi.id);
    float pct = m.scale * 100;
    if (SliderPct(mi.name, &pct, 50, 250, "%.0f%%")) m.scale = pct / 100;
    if (ImGui::IsItemDeactivatedAfterEdit()) SaveConfig();
  }
  EndCard();
}

static void PageSettings() {
  auto& c = config();
  float s = Scale();
  Heading("Settings");
  ImGui::Spacing();

  BeginCard("##accent");
  ImGui::PushFont(fBold);
  ImGui::TextUnformatted("Accent colour");
  ImGui::PopFont();
  struct Swatch { const char* name; float r, g, b; };
  static const Swatch kSwatches[] = {{"Blue", 0.231f, 0.510f, 0.965f},   {"Sky", 0.055f, 0.647f, 0.914f},
                                     {"Violet", 0.545f, 0.361f, 0.965f}, {"Emerald", 0.063f, 0.725f, 0.506f},
                                     {"Rose", 0.957f, 0.247f, 0.369f},   {"Amber", 0.961f, 0.620f, 0.043f}};
  for (int i = 0; i < (int)std::size(kSwatches); i++) {
    auto& sw = kSwatches[i];
    if (i) ImGui::SameLine();
    ImGui::PushID(i);
    ImVec2 p = ImGui::GetCursorScreenPos();
    float d = 30 * s;
    if (ImGui::InvisibleButton("##sw", {d, d})) {
      c.accent[0] = sw.r;
      c.accent[1] = sw.g;
      c.accent[2] = sw.b;
      SaveConfig();
    }
    if (ImGui::IsItemHovered()) ImGui::SetTooltip("%s", sw.name);
    bool sel = std::fabs(c.accent[0] - sw.r) < 0.01f && std::fabs(c.accent[1] - sw.g) < 0.01f &&
               std::fabs(c.accent[2] - sw.b) < 0.01f;
    ImDrawList* dl = ImGui::GetWindowDrawList();
    ImVec2 ctr{p.x + d / 2, p.y + d / 2};
    dl->AddCircleFilled(ctr, d / 2 - (sel ? 4 * s : 1 * s), U32({sw.r, sw.g, sw.b, 1}), 32);
    if (sel) dl->AddCircle(ctr, d / 2 - 1 * s, IM_COL32_WHITE, 32, 2 * s);
    ImGui::PopID();
  }
  ImGui::SameLine();
  ImGui::SetCursorPosY(ImGui::GetCursorPosY() + 2 * s);
  ImGui::ColorEdit3("##custom", c.accent, ImGuiColorEditFlags_NoInputs | ImGuiColorEditFlags_NoLabel);
  if (ImGui::IsItemDeactivatedAfterEdit()) SaveConfig();
  EndCard();

  BeginCard("##look");
  float op = c.panelOpacity * 100;
  if (SliderPct("HUD background", &op, 0, 100, "%.0f%%")) c.panelOpacity = op / 100;
  if (ImGui::IsItemDeactivatedAfterEdit()) SaveConfig();
  float sc = g_pendingScale * 100;
  if (SliderPct("Menu and HUD scale", &sc, 60, 200, "%.0f%%")) g_pendingScale = sc / 100;
  if (ImGui::IsItemDeactivatedAfterEdit()) {
    c.uiScale = g_pendingScale;
    g_fontsDirty = true;  // fonts are rebuilt at the new size before the next frame
    SaveConfig();
  }
  EndCard();

  BeginCard("##keys");
  float right = ImGui::GetCursorPosX() + ImGui::GetContentRegionAvail().x;
  ImGui::AlignTextToFramePadding();
  ImGui::TextUnformatted("Menu key");
  bool waiting = g_binding && g_bindTarget == &c.menuKey;
  std::string label = waiting ? "Press a key..." : KeyName(c.menuKey);
  label += "##bind";
  float bw = 170 * s;
  ImGui::SameLine(right - bw);
  if (PillButton(label.c_str(), waiting, bw)) StartBinding(&c.menuKey);
  Muted("Esc also closes the menu. Esc while choosing a key cancels.");
  EndCard();
}

static void PageAbout() {
  float s = Scale();
  Heading("About");
  ImGui::Spacing();
  BeginCard("##about");
  auto row = [&](const char* k, const std::string& v) {
    ImGui::PushStyleColor(ImGuiCol_Text, Slate(400));
    ImGui::TextUnformatted(k);
    ImGui::PopStyleColor();
    ImGui::SameLine(150 * s);
    ImGui::TextWrapped("%s", v.c_str());
  };
  auto narrow = [](const std::wstring& w) {
    if (w.empty()) return std::string();
    int n = WideCharToMultiByte(CP_UTF8, 0, w.c_str(), (int)w.size(), nullptr, 0, nullptr, nullptr);
    std::string out(n, '\0');
    WideCharToMultiByte(CP_UTF8, 0, w.c_str(), (int)w.size(), out.data(), n, nullptr, nullptr);
    return out;
  };
  row("Jace OneClient", std::string("Bedrock ") + JACE_VERSION);
  row("Made for", "Minecraft Bedrock 1.26.71.1 (Windows)");
  row("Game file", narrow(GameVersion()));
  row("Graphics", RendererName());
  row("Settings file", narrow(ConfigPath()));
  EndCard();
  BeginCard("##licence");
  Muted("Jace OneClient is free software under the GNU General Public License v3.0. "
        "Uses Dear ImGui (MIT), MinHook (BSD-2-Clause), nlohmann/json (MIT) and the Outfit font (SIL OFL 1.1).");
  EndCard();
  ImGui::Spacing();
  if (DangerButton("Unload Jace OneClient")) {
    SetMenuOpen(false);
    g_unloadRequested = true;
  }
  Muted("Takes the overlay out of the game. Use the injector to put it back.");
}

static void DrawMenu() {
  ImGuiIO& io = ImGui::GetIO();
  ImVec2 ds = io.DisplaySize;
  float s = Scale();
  ImGui::GetBackgroundDrawList()->AddRectFilled({0, 0}, ds, U32(Slate(950, 0.45f)));

  ImVec2 size{std::min(780 * s, ds.x - 40), std::min(520 * s, ds.y - 40)};
  ImGui::SetNextWindowSize(size, ImGuiCond_Always);
  ImGui::SetNextWindowPos({ds.x / 2, ds.y / 2}, ImGuiCond_Appearing, {0.5f, 0.5f});
  ImGui::PushStyleVar(ImGuiStyleVar_WindowPadding, ImVec2(0, 0));
  bool open = true;
  ImGui::Begin("Jace OneClient##menu", &open,
               ImGuiWindowFlags_NoTitleBar | ImGuiWindowFlags_NoCollapse | ImGuiWindowFlags_NoSavedSettings |
                   ImGuiWindowFlags_NoScrollbar | ImGuiWindowFlags_NoResize);
  ImGui::PopStyleVar();
  ImDrawList* dl = ImGui::GetWindowDrawList();
  ImVec2 wp = ImGui::GetWindowPos(), ws = ImGui::GetWindowSize();
  const float navW = 190 * s, headH = 64 * s;

  // Sidebar background + header
  dl->AddRectFilled(wp, {wp.x + navW, wp.y + ws.y}, U32(Slate(950, 0.55f)), ImGui::GetStyle().WindowRounding,
                    ImDrawFlags_RoundCornersLeft);
  dl->AddLine({wp.x + navW, wp.y}, {wp.x + navW, wp.y + ws.y}, IM_COL32(255, 255, 255, 14));
  // Accent glow in the corner
  dl->AddRectFilledMultiColor({wp.x + navW, wp.y}, {wp.x + ws.x, wp.y + headH * 1.6f}, U32(Accent(0.10f)),
                              U32(Accent(0.0f)), U32(Accent(0.0f)), U32(Accent(0.0f)));

  // Brand
  ImGui::SetCursorPos({20 * s, 20 * s});
  ImVec2 bp = ImGui::GetCursorScreenPos();
  float logo = 28 * s;
  dl->AddRectFilled(bp, {bp.x + logo, bp.y + logo}, U32(Accent()), 8 * s);
  ImVec2 js = TextSize(fTitle, fTitle->FontSize * 0.8f, "J");
  dl->AddText(fTitle, fTitle->FontSize * 0.8f, {bp.x + (logo - js.x) / 2, bp.y + (logo - js.y) / 2}, IM_COL32_WHITE,
              "J");
  ImGui::SetCursorPos({20 * s + logo + 10 * s, 18 * s});
  ImGui::BeginGroup();
  ImGui::PushFont(fBold);
  ImGui::TextUnformatted("Jace OneClient");
  ImGui::PopFont();
  ImGui::SetCursorPosY(ImGui::GetCursorPosY() - 8 * s);
  ImGui::PushFont(fSmall);
  ImGui::PushStyleColor(ImGuiCol_Text, Accent(1, 0.3f));
  ImGui::TextUnformatted("Bedrock Edition");
  ImGui::PopStyleColor();
  ImGui::PopFont();
  ImGui::EndGroup();

  // Nav
  static const char* kTabs[] = {"Mods", "HUD", "Settings", "About"};
  ImGui::SetCursorPos({12 * s, headH + 20 * s});
  for (int i = 0; i < 4; i++) {
    ImGui::SetCursorPosX(12 * s);
    ImVec2 p = ImGui::GetCursorScreenPos();
    ImVec2 sz{navW - 24 * s, 38 * s};
    ImGui::PushID(i);
    if (ImGui::InvisibleButton("##nav", sz)) g_tab = i;
    float t = Anim(ImGui::GetItemID(), g_tab == i ? 1.0f : (ImGui::IsItemHovered() ? 0.35f : 0.0f));
    dl->AddRectFilled(p, {p.x + sz.x, p.y + sz.y}, U32(Accent(0.22f * t)), sz.y / 2);
    if (g_tab == i) dl->AddCircleFilled({p.x + 16 * s, p.y + sz.y / 2}, 3.5f * s, U32(Accent(1, 0.2f)), 16);
    ImVec2 ts = TextSize(fBold, fBold->FontSize, kTabs[i]);
    dl->AddText(fBold, fBold->FontSize, {p.x + 30 * s, p.y + (sz.y - ts.y) / 2},
                U32(g_tab == i ? Slate(100) : Slate(400)), kTabs[i]);
    ImGui::PopID();
  }
  // Footer in sidebar
  {
    ImVec2 fp{wp.x + 20 * s, wp.y + ws.y - 34 * s};
    std::string k = KeyName(config().menuKey) + " to close";
    dl->AddText(fSmall, fSmall->FontSize, fp, U32(Slate(400, 0.8f)), k.c_str());
  }

  // Close button
  {
    float d = 30 * s;
    ImGui::SetCursorPos({ws.x - d - 16 * s, 16 * s});
    ImVec2 p = ImGui::GetCursorScreenPos();
    if (ImGui::InvisibleButton("##close", {d, d})) open = false;
    bool h = ImGui::IsItemHovered();
    dl->AddCircleFilled({p.x + d / 2, p.y + d / 2}, d / 2, U32(h ? Slate(700) : Slate(800, 0.8f)), 24);
    float k = 5 * s;
    ImVec2 c{p.x + d / 2, p.y + d / 2};
    dl->AddLine({c.x - k, c.y - k}, {c.x + k, c.y + k}, U32(Slate(300)), 1.8f * s);
    dl->AddLine({c.x - k, c.y + k}, {c.x + k, c.y - k}, U32(Slate(300)), 1.8f * s);
  }

  // Content
  ImGui::SetCursorPos({navW + 24 * s, 22 * s});
  ImGui::PushStyleVar(ImGuiStyleVar_WindowPadding, ImVec2(0, 0));
  ImGui::BeginChild("##content", {ws.x - navW - 24 * s - 54 * s, ws.y - 22 * s - 18 * s}, ImGuiChildFlags_None,
                    ImGuiWindowFlags_NoBackground);
  ImGui::PopStyleVar();
  ImGui::PushStyleVar(ImGuiStyleVar_WindowPadding, ImVec2(16 * s, 14 * s));
  switch (g_tab) {
    case 0: PageMods(); break;
    case 1: PageHud(); break;
    case 2: PageSettings(); break;
    default: PageAbout(); break;
  }
  ImGui::PopStyleVar();
  ImGui::EndChild();
  ImGui::End();
  if (!open) {
    SetMenuOpen(false);
    SaveConfig();
  }
}

// ---- keys ----
static bool g_menuKeyWasDown = false;

static void HandleKeys() {
  auto& c = config();
  if (g_binding) {
    for (int vk = 1; vk < 256; vk++) {
      bool down = (GetAsyncKeyState(vk) & 0x8000) != 0;
      bool pressed = down && !g_prevKeys[vk];
      g_prevKeys[vk] = down;
      if (!pressed || vk == VK_LBUTTON || vk == VK_RBUTTON || vk == VK_MBUTTON) continue;
      if (vk == VK_SHIFT || vk == VK_CONTROL || vk == VK_MENU) continue;  // wait for the left/right version
      if (vk != VK_ESCAPE && g_bindTarget) *g_bindTarget = vk;
      g_binding = false;
      g_bindTarget = nullptr;
      g_menuKeyWasDown = true;
      SaveConfig();
      break;
    }
    return;
  }
  bool down = KeyHeld(c.menuKey);
  if (down && !g_menuKeyWasDown) {
    if (g_editor) {
      SetHudEditor(false);
      SaveConfig();
    } else {
      SetMenuOpen(!g_menu);
      if (!g_menu) SaveConfig();
    }
  }
  g_menuKeyWasDown = down;
  if (MenuOpen() && ImGui::IsKeyPressed(ImGuiKey_Escape, false)) {
    SetMenuOpen(false);
    SetHudEditor(false);
    SaveConfig();
  }
}

void UiFrame() {
  HandleKeys();
  RefreshAccentColours();
  ImGuiIO& io = ImGui::GetIO();
  bool capture = MenuOpen();
  io.MouseDrawCursor = capture;
  if (capture) {
    io.ConfigFlags &= ~ImGuiConfigFlags_NoMouse;
    ClipCursor(nullptr);
  } else {
    io.ConfigFlags |= ImGuiConfigFlags_NoMouse;
  }
  if (g_editor) DrawHudEditorGrid();
  DrawHud();
  if (g_editor) DrawHudEditor();
  if (g_menu) DrawMenu();
}

}  // namespace jace
