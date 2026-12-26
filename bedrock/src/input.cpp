// Keyboard and mouse state for keystrokes and CPS. Only reads key state (GetAsyncKeyState)
// while the game window is in front; it never sends input to the game. GPL-3.0-or-later.
#include "state.h"

#include <timeapi.h>

#include <chrono>
#include <deque>
#include <mutex>
#include <thread>

namespace jace {

using Clock = std::chrono::steady_clock;

static std::atomic<HWND> g_hwnd{nullptr};
static std::atomic<bool> g_running{false};
static std::thread g_thread;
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

static void Loop() {
  bool wasL = false, wasR = false;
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
    std::this_thread::sleep_for(std::chrono::milliseconds(1));
  }
}

void StartInputThread() {
  if (g_running.exchange(true)) return;
  timeBeginPeriod(1);
  g_thread = std::thread(Loop);
}

void StopInputThread() {
  if (!g_running.exchange(false)) return;
  if (g_thread.joinable()) g_thread.join();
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
