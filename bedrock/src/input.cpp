// Keyboard and mouse state for keystrokes and CPS. Only reads key state (GetAsyncKeyState)
// while the game window is in front; it never sends input to the game. GPL-3.0-or-later.
#include "state.h"

#include <timeapi.h>

#include <chrono>
#include <deque>
#include <mutex>

namespace jace {

using Clock = std::chrono::steady_clock;

static std::atomic<HWND> g_hwnd{nullptr};
static std::atomic<bool> g_running{false};
// A plain Win32 thread: a std::thread still running when the game quits would abort it.
static HANDLE g_thread = nullptr;
static std::mutex g_mutex;
static std::deque<Clock::time_point> g_left, g_right;

void SetGameWindow(HWND hwnd) { g_hwnd = hwnd; }
HWND GameWindow() { return g_hwnd; }

bool GameFocused() {
  HWND h = g_hwnd;
  if (!h) return false;
  HWND fg = GetForegroundWindow();
  return fg == h || GetAncestor(h, GA_ROOT) == fg;
}

bool KeyHeld(int vk) { return GameFocused() && (GetAsyncKeyState(vk) & 0x8000) != 0; }

static void Trim(std::deque<Clock::time_point>& d, Clock::time_point now) {
  while (!d.empty() && now - d.front() > std::chrono::seconds(1)) d.pop_front();
}

// ---- toggle sprint ----
// Minecraft keeps you sprinting once sprint starts, until you stop, bump into something or
// get hungry. So while toggle sprint is on and you walk forward, this taps the game's sprint
// key for a moment (and again every 400 ms, to pick sprint back up after a stop): the same
// as pressing it yourself. It never holds the key down, so Ctrl+key shortcuts aren't affected.
static std::atomic<bool> g_sprintOn{true};
bool SprintToggled() { return g_sprintOn; }
void SetSprintToggled(bool on) { g_sprintOn = on; }

static void SendKey(int vk, bool down) {
  INPUT in{};
  in.type = INPUT_KEYBOARD;
  in.ki.wScan = static_cast<WORD>(MapVirtualKeyW(vk, MAPVK_VK_TO_VSC));
  in.ki.dwFlags = KEYEVENTF_SCANCODE | (down ? 0 : KEYEVENTF_KEYUP);
  if (vk == VK_RCONTROL || vk == VK_RMENU || vk == VK_INSERT || vk == VK_DELETE || vk == VK_HOME || vk == VK_END ||
      vk == VK_PRIOR || vk == VK_NEXT || vk == VK_LEFT || vk == VK_RIGHT || vk == VK_UP || vk == VK_DOWN)
    in.ki.dwFlags |= KEYEVENTF_EXTENDEDKEY;
  SendInput(1, &in, sizeof(in));
}

// True while the game has hidden the mouse pointer, i.e. you're playing, not in a menu or chat.
static bool PointerHidden() {
  CURSORINFO ci{sizeof(ci)};
  if (!GetCursorInfo(&ci)) return false;
  return !(ci.flags & CURSOR_SHOWING) || ci.hCursor == nullptr;
}

static bool Down(int vk) { return (GetAsyncKeyState(vk) & 0x8000) != 0; }

struct SprintState {
  bool wasToggle = false, wasForward = false, tapping = false;
  int tapKey = 0;
  Clock::time_point lastTap{}, releaseAt{}, ignoreUntil{};
};

static void SprintTick(SprintState& st, bool focused, Clock::time_point now) {
  const auto& c = config();
  bool enabled = false;
  for (auto& m : c.modules)
    if (m.id == "sprint") enabled = m.enabled;
  if (st.tapping && now >= st.releaseAt) {
    SendKey(st.tapKey, false);
    st.tapping = false;
    st.ignoreUntil = now + std::chrono::milliseconds(60);
  }
  if (!enabled || !focused) {
    st.wasToggle = st.wasForward = false;
    return;
  }
  bool ours = st.tapping || now < st.ignoreUntil;  // our own tap shows up as a key press
  bool toggle = Down(c.sprintToggleKey);
  if (!ours) {
    if (toggle && !st.wasToggle) g_sprintOn = !g_sprintOn;
    st.wasToggle = toggle;
  }
  bool forward = Down(c.forwardKey) && (!c.sprintOnlyInGame || PointerHidden());
  bool userHoldsSprint = !ours && Down(c.sprintKey);
  if (g_sprintOn && forward && !userHoldsSprint && !st.tapping &&
      (!st.wasForward || now - st.lastTap > std::chrono::milliseconds(400))) {
    st.tapKey = c.sprintKey;
    SendKey(st.tapKey, true);
    st.tapping = true;
    st.lastTap = now;
    st.releaseAt = now + std::chrono::milliseconds(30);
  }
  st.wasForward = forward;
}

static DWORD WINAPI Loop(LPVOID) {
  bool wasL = false, wasR = false;
  SprintState sprint;
  // Mouse buttons can be swapped in Windows settings; GetAsyncKeyState reports physical buttons.
  while (g_running) {
    bool focused = GameFocused() && !MenuOpen();
    bool l = focused && (GetAsyncKeyState(VK_LBUTTON) & 0x8000);
    bool r = focused && (GetAsyncKeyState(VK_RBUTTON) & 0x8000);
    auto now = Clock::now();
    {
      std::lock_guard lock(g_mutex);
      if (l && !wasL) g_left.push_back(now);
      if (r && !wasR) g_right.push_back(now);
      Trim(g_left, now);
      Trim(g_right, now);
    }
    wasL = l;
    wasR = r;
    SprintTick(sprint, focused, now);
    Sleep(1);
  }
  if (sprint.tapping) SendKey(sprint.tapKey, false);
  return 0;
}

void StartInputThread() {
  if (g_running.exchange(true)) return;
  timeBeginPeriod(1);
  g_thread = CreateThread(nullptr, 0, Loop, nullptr, 0, nullptr);
}

void StopInputThread() {
  if (!g_running.exchange(false)) return;
  if (g_thread) {
    WaitForSingleObject(g_thread, 2000);
    CloseHandle(g_thread);
    g_thread = nullptr;
  }
  timeEndPeriod(1);
}

int LeftCps() {
  std::lock_guard lock(g_mutex);
  Trim(g_left, Clock::now());
  return static_cast<int>(g_left.size());
}

int RightCps() {
  std::lock_guard lock(g_mutex);
  Trim(g_right, Clock::now());
  return static_cast<int>(g_right.size());
}

}  // namespace jace
