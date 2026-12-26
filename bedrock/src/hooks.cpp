// Rendering hooks. Finds the DXGI swap chain's Present / ResizeBuffers and the D3D12
// command queue's ExecuteCommandLists by making throwaway devices of our own and reading
// their vtables (these live in Windows' dxgi.dll / D3D12Core.dll, not in the game, so no
// game-specific offsets are needed). Draws Dear ImGui with the D3D11 backend: directly on
// D3D11, and through D3D11On12 on D3D12. GPL-3.0-or-later.
#include "state.h"

#include <d3d11.h>
#include <d3d11on12.h>
#include <d3d12.h>
#include <dxgi1_4.h>

#include <MinHook.h>
#include <imgui.h>
#include <imgui_impl_dx11.h>
#include <imgui_impl_win32.h>

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <mutex>
#include <string>
#include <vector>

extern IMGUI_IMPL_API LRESULT ImGui_ImplWin32_WndProcHandler(HWND, UINT, WPARAM, LPARAM);

namespace jace {

template <typename T>
static void SafeRelease(T*& p) {
  if (p) {
    p->Release();
    p = nullptr;
  }
}

// ---- vtable indices (fixed by the COM interface layout in the Windows SDK) ----
constexpr int kPresent = 8;           // IDXGISwapChain::Present
constexpr int kResizeBuffers = 13;    // IDXGISwapChain::ResizeBuffers
constexpr int kPresent1 = 22;         // IDXGISwapChain1::Present1
constexpr int kResizeBuffers1 = 39;   // IDXGISwapChain3::ResizeBuffers1
constexpr int kExecuteCmdLists = 10;  // ID3D12CommandQueue::ExecuteCommandLists

using PresentFn = HRESULT(STDMETHODCALLTYPE*)(IDXGISwapChain*, UINT, UINT);
using Present1Fn = HRESULT(STDMETHODCALLTYPE*)(IDXGISwapChain1*, UINT, UINT, const DXGI_PRESENT_PARAMETERS*);
using ResizeBuffersFn = HRESULT(STDMETHODCALLTYPE*)(IDXGISwapChain*, UINT, UINT, UINT, DXGI_FORMAT, UINT);
using ResizeBuffers1Fn = HRESULT(STDMETHODCALLTYPE*)(IDXGISwapChain3*, UINT, UINT, UINT, DXGI_FORMAT, UINT,
                                                      const UINT*, IUnknown* const*);
using ExecuteCmdListsFn = void(STDMETHODCALLTYPE*)(ID3D12CommandQueue*, UINT, ID3D12CommandList* const*);
using SetCursorPosFn = BOOL(WINAPI*)(int, int);
using ClipCursorFn = BOOL(WINAPI*)(const RECT*);

// D3D11 and D3D12 swap chains may (or may not) share code; we hook every distinct address
// found, so each hook kind has a couple of slots, each with its own trampoline.
constexpr int kSlots = 2;
static PresentFn o_present[kSlots];
static Present1Fn o_present1[kSlots];
static ResizeBuffersFn o_resize[kSlots];
static ResizeBuffers1Fn o_resize1[kSlots];
static ExecuteCmdListsFn o_ecl[kSlots];
static SetCursorPosFn o_setCursorPos;
static ClipCursorFn o_clipCursor;
static std::vector<void*> g_hooked;

// ---- renderer state (touched only on the game's present thread) ----
enum class Api { None, D3D11, D3D12 };
static Api g_api = Api::None;
static IDXGISwapChain* g_swapchain = nullptr;  // not AddRef'd: identity only
static HWND g_hwnd = nullptr;
static WNDPROC g_origWndProc = nullptr;
static bool g_imgui = false;
static ID3D11Device* g_dev = nullptr;
static ID3D11DeviceContext* g_ctx = nullptr;
static ID3D11RenderTargetView* g_rtv11 = nullptr;  // D3D11: current back buffer
static ID3D11On12Device* g_on12 = nullptr;
static std::vector<ID3D11Resource*> g_wrapped;     // D3D12: one per back buffer
static std::vector<ID3D11RenderTargetView*> g_rtv12;
static std::atomic<ID3D12CommandQueue*> g_queue{nullptr};
static std::atomic<bool> g_rendererGone{false};
static thread_local int t_depth = 0;  // Present1 may call Present inside dxgi; draw once
static std::wstring g_capturePath;
static std::mutex g_captureMutex;
static const char* g_rendererName = "waiting for the game to draw";

const char* RendererName() { return g_rendererName; }

void RequestCapture(const wchar_t* path) {
  std::lock_guard lock(g_captureMutex);
  g_capturePath = path ? path : L"";
}

// ---- input ----
static bool IsInputMessage(UINT msg) {
  switch (msg) {
    case WM_MOUSEMOVE: case WM_LBUTTONDOWN: case WM_LBUTTONDBLCLK: case WM_RBUTTONDOWN: case WM_RBUTTONDBLCLK:
    case WM_MBUTTONDOWN: case WM_MBUTTONDBLCLK: case WM_XBUTTONDOWN: case WM_XBUTTONDBLCLK: case WM_MOUSEWHEEL:
    case WM_MOUSEHWHEEL: case WM_KEYDOWN: case WM_SYSKEYDOWN: case WM_CHAR: case WM_SYSCHAR: case WM_UNICHAR:
    case WM_INPUT:
      return true;
  }
  return false;  // button-up / key-up still reach the game so nothing gets stuck down
}

static LRESULT CALLBACK WndProcHook(HWND hwnd, UINT msg, WPARAM wp, LPARAM lp) {
  if (g_imgui && MenuOpen()) {
    LRESULT r = ImGui_ImplWin32_WndProcHandler(hwnd, msg, wp, lp);
    if (msg == WM_SETCURSOR && r) return TRUE;
    if (IsInputMessage(msg)) {
      if (msg == WM_INPUT) DefWindowProcW(hwnd, msg, wp, lp);  // lets Windows free the raw input
      return 0;
    }
  } else if (g_imgui) {
    // Keep ImGui's idea of key-up / focus right even while the menu is closed.
    if (msg == WM_KEYUP || msg == WM_SYSKEYUP || msg == WM_KILLFOCUS || msg == WM_SETFOCUS)
      ImGui_ImplWin32_WndProcHandler(hwnd, msg, wp, lp);
  }
  return CallWindowProcW(g_origWndProc, hwnd, msg, wp, lp);
}

// While the menu is open the game must not pull the mouse back to the middle of the window.
static BOOL WINAPI SetCursorPosHook(int x, int y) {
  if (MenuOpen() && g_imgui) return TRUE;
  return o_setCursorPos(x, y);
}
static BOOL WINAPI ClipCursorHook(const RECT* r) {
  if (MenuOpen() && g_imgui && r) return TRUE;
  return o_clipCursor(r);
}

// ---- screenshot for CI (BMP of the frame with the overlay on it) ----
static void CaptureIfRequested(ID3D11Resource* backbuffer) {
  std::wstring path;
  {
    std::lock_guard lock(g_captureMutex);
    path.swap(g_capturePath);
  }
  if (path.empty() || !backbuffer) return;
  ID3D11Texture2D* tex = nullptr;
  if (FAILED(backbuffer->QueryInterface(IID_PPV_ARGS(&tex)))) return;
  D3D11_TEXTURE2D_DESC d{};
  tex->GetDesc(&d);
  bool bgra = d.Format == DXGI_FORMAT_B8G8R8A8_UNORM || d.Format == DXGI_FORMAT_B8G8R8A8_UNORM_SRGB;
  bool rgba = d.Format == DXGI_FORMAT_R8G8B8A8_UNORM || d.Format == DXGI_FORMAT_R8G8B8A8_UNORM_SRGB;
  if ((!bgra && !rgba) || d.SampleDesc.Count != 1) {
    tex->Release();
    return;
  }
  D3D11_TEXTURE2D_DESC sd = d;
  sd.Usage = D3D11_USAGE_STAGING;
  sd.BindFlags = 0;
  sd.CPUAccessFlags = D3D11_CPU_ACCESS_READ;
  sd.MiscFlags = 0;
  sd.MipLevels = 1;
  sd.ArraySize = 1;
  ID3D11Texture2D* staging = nullptr;
  if (SUCCEEDED(g_dev->CreateTexture2D(&sd, nullptr, &staging))) {
    g_ctx->CopySubresourceRegion(staging, 0, 0, 0, 0, tex, 0, nullptr);
    D3D11_MAPPED_SUBRESOURCE m{};
    if (SUCCEEDED(g_ctx->Map(staging, 0, D3D11_MAP_READ, 0, &m))) {
      FILE* f = nullptr;
      if (_wfopen_s(&f, path.c_str(), L"wb") == 0 && f) {
        const UINT w = d.Width, h = d.Height, rowBytes = w * 4, size = rowBytes * h;
        BITMAPFILEHEADER fh{0x4D42, static_cast<DWORD>(sizeof(BITMAPFILEHEADER) + sizeof(BITMAPINFOHEADER) + size), 0, 0,
                            sizeof(BITMAPFILEHEADER) + sizeof(BITMAPINFOHEADER)};
        BITMAPINFOHEADER ih{sizeof(BITMAPINFOHEADER), (LONG)w, -(LONG)h, 1, 32, BI_RGB, size, 2835, 2835, 0, 0};
        fwrite(&fh, sizeof fh, 1, f);
        fwrite(&ih, sizeof ih, 1, f);
        std::vector<unsigned char> row(rowBytes);
        for (UINT y = 0; y < h; y++) {
          memcpy(row.data(), static_cast<unsigned char*>(m.pData) + y * m.RowPitch, rowBytes);
          for (UINT x = 0; x < w; x++) {
            unsigned char* p = &row[x * 4];
            if (rgba) std::swap(p[0], p[2]);
            p[3] = 255;
          }
          fwrite(row.data(), 1, rowBytes, f);
        }
        fclose(f);
      }
      g_ctx->Unmap(staging, 0);
    }
    staging->Release();
  }
  tex->Release();
}

// ---- renderer setup / teardown ----
static void ReleaseBuffers() {
  SafeRelease(g_rtv11);
  for (auto*& r : g_rtv12) SafeRelease(r);
  for (auto*& r : g_wrapped) SafeRelease(r);
  g_rtv12.clear();
  g_wrapped.clear();
  if (g_ctx && g_api == Api::D3D12) {  // our own D3D11On12 context; never clear the game's D3D11 one
    g_ctx->ClearState();
    g_ctx->Flush();  // D3D11On12 keeps wrapped buffers alive until a flush
  }
}

static void TeardownRenderer() {
  if (g_imgui) {
    ImGui_ImplDX11_Shutdown();
    ImGui_ImplWin32_Shutdown();
    ImGui::DestroyContext();
    g_imgui = false;
  }
  ReleaseBuffers();
  SafeRelease(g_on12);
  SafeRelease(g_ctx);
  SafeRelease(g_dev);
  if (g_hwnd && g_origWndProc) {
    SetWindowLongPtrW(g_hwnd, GWLP_WNDPROC, reinterpret_cast<LONG_PTR>(g_origWndProc));
    g_origWndProc = nullptr;
  }
  g_hwnd = nullptr;
  g_swapchain = nullptr;
  g_api = Api::None;
}

static HWND FindGameWindow(IDXGISwapChain* sc) {
  DXGI_SWAP_CHAIN_DESC desc{};
  if (SUCCEEDED(sc->GetDesc(&desc)) && desc.OutputWindow) return desc.OutputWindow;
  // Fallback: the biggest visible top-level window of this process.
  struct Ctx { HWND best; LONG area; } c{nullptr, 0};
  EnumWindows(
      [](HWND h, LPARAM lp) -> BOOL {
        DWORD pid = 0;
        GetWindowThreadProcessId(h, &pid);
        if (pid != GetCurrentProcessId() || !IsWindowVisible(h)) return TRUE;
        RECT r{};
        GetClientRect(h, &r);
        auto* c = reinterpret_cast<Ctx*>(lp);
        LONG a = (r.right - r.left) * (r.bottom - r.top);
        if (a > c->area) { c->area = a; c->best = h; }
        return TRUE;
      },
      reinterpret_cast<LPARAM>(&c));
  return c.best;
}

static bool SetupRenderer(IDXGISwapChain* sc) {
  ID3D12Device* dev12 = nullptr;
  if (SUCCEEDED(sc->GetDevice(IID_PPV_ARGS(&dev12)))) {
    ID3D12CommandQueue* q = g_queue.load();
    if (!q) {  // the game hasn't submitted work since we hooked; try next frame
      dev12->Release();
      return false;
    }
    ID3D12Device* qdev = nullptr;
    bool same = SUCCEEDED(q->GetDevice(IID_PPV_ARGS(&qdev))) && qdev == dev12;
    SafeRelease(qdev);
    if (!same) {  // captured a queue of some other device; catch another
      if (g_queue.compare_exchange_strong(q, nullptr)) q->Release();
      dev12->Release();
      return false;
    }
    IUnknown* queues[] = {q};
    HRESULT hr = D3D11On12CreateDevice(dev12, D3D11_CREATE_DEVICE_BGRA_SUPPORT, nullptr, 0, queues, 1, 0, &g_dev,
                                       &g_ctx, nullptr);
    dev12->Release();
    if (FAILED(hr) || FAILED(g_dev->QueryInterface(IID_PPV_ARGS(&g_on12)))) {
      SafeRelease(g_ctx);
      SafeRelease(g_dev);
      return false;
    }
    g_api = Api::D3D12;
    g_rendererName = "DirectX 12 (via D3D11On12)";
  } else if (SUCCEEDED(sc->GetDevice(IID_PPV_ARGS(&g_dev)))) {
    g_dev->GetImmediateContext(&g_ctx);
    g_api = Api::D3D11;
    g_rendererName = "DirectX 11";
  } else {
    return false;
  }

  g_swapchain = sc;
  g_hwnd = FindGameWindow(sc);
  if (!g_hwnd) {
    TeardownRenderer();
    return false;
  }
  SetGameWindow(g_hwnd);
  g_origWndProc =
      reinterpret_cast<WNDPROC>(SetWindowLongPtrW(g_hwnd, GWLP_WNDPROC, reinterpret_cast<LONG_PTR>(WndProcHook)));

  IMGUI_CHECKVERSION();
  ImGui::CreateContext();
  ImGuiIO& io = ImGui::GetIO();
  io.IniFilename = nullptr;
  io.LogFilename = nullptr;
  ImGui_ImplWin32_Init(g_hwnd);
  ImGui_ImplDX11_Init(g_dev, g_ctx);
  g_imgui = true;
  UiInit(ImGui_ImplWin32_GetDpiScaleForHwnd(g_hwnd));
  return true;
}

static bool EnsureBuffers() {
  if (g_api == Api::D3D11) {
    if (g_rtv11) return true;
    ID3D11Texture2D* bb = nullptr;
    if (FAILED(g_swapchain->GetBuffer(0, IID_PPV_ARGS(&bb)))) return false;
    HRESULT hr = g_dev->CreateRenderTargetView(bb, nullptr, &g_rtv11);
    bb->Release();
    return SUCCEEDED(hr);
  }
  if (!g_wrapped.empty()) return true;
  DXGI_SWAP_CHAIN_DESC desc{};
  if (FAILED(g_swapchain->GetDesc(&desc))) return false;
  for (UINT i = 0; i < desc.BufferCount; i++) {
    ID3D12Resource* res = nullptr;
    if (FAILED(g_swapchain->GetBuffer(i, IID_PPV_ARGS(&res)))) break;
    D3D11_RESOURCE_FLAGS flags{D3D11_BIND_RENDER_TARGET};
    ID3D11Resource* wrapped = nullptr;
    HRESULT hr = g_on12->CreateWrappedResource(res, &flags, D3D12_RESOURCE_STATE_PRESENT,
                                               D3D12_RESOURCE_STATE_PRESENT, IID_PPV_ARGS(&wrapped));
    res->Release();
    if (FAILED(hr)) break;
    ID3D11RenderTargetView* rtv = nullptr;
    if (FAILED(g_dev->CreateRenderTargetView(wrapped, nullptr, &rtv))) {
      wrapped->Release();
      break;
    }
    g_wrapped.push_back(wrapped);
    g_rtv12.push_back(rtv);
  }
  if (g_wrapped.size() != desc.BufferCount) {
    ReleaseBuffers();
    return false;
  }
  return true;
}

static void DrawImGuiFrame() {
  if (UiFontsDirty()) {
    UiRebuildFonts();
    ImGui_ImplDX11_InvalidateDeviceObjects();  // recreated (with the new font texture) by NewFrame
  }
  ImGui_ImplDX11_NewFrame();
  ImGui_ImplWin32_NewFrame();
  ImGui::NewFrame();
  UiFrame();
  ImGui::Render();
}

// ImGui works in window (client) pixels, so the mouse lines up. If the game's picture is a
// different size than its window (render scaling, a window clamped to a small screen), stretch
// what ImGui drew to the picture's size.
static void FitDrawDataToBuffer(IDXGISwapChain* sc) {
  ImDrawData* dd = ImGui::GetDrawData();
  DXGI_SWAP_CHAIN_DESC d{};
  if (!dd || FAILED(sc->GetDesc(&d)) || dd->DisplaySize.x <= 0 || dd->DisplaySize.y <= 0) return;
  ImVec2 buf{static_cast<float>(d.BufferDesc.Width), static_cast<float>(d.BufferDesc.Height)};
  if (std::fabs(buf.x - dd->DisplaySize.x) < 0.5f && std::fabs(buf.y - dd->DisplaySize.y) < 0.5f) return;
  ImVec2 k{buf.x / dd->DisplaySize.x, buf.y / dd->DisplaySize.y};
  for (ImDrawList* list : dd->CmdLists)
    for (ImDrawVert& v : list->VtxBuffer) {
      v.pos.x = (v.pos.x - dd->DisplayPos.x) * k.x + dd->DisplayPos.x;
      v.pos.y = (v.pos.y - dd->DisplayPos.y) * k.y + dd->DisplayPos.y;
    }
  dd->ScaleClipRects(k);
  dd->DisplaySize = buf;
}

static void OnPresent(IDXGISwapChain* sc) {
  if (g_unloadRequested) {
    if (!g_rendererGone) {
      TeardownRenderer();
      g_rendererGone = true;
    }
    return;
  }
  if (g_swapchain && sc != g_swapchain) {
    // Only follow a new swap chain if it is for the game window (the old one was replaced).
    DXGI_SWAP_CHAIN_DESC d{};
    if (FAILED(sc->GetDesc(&d)) || d.OutputWindow != g_hwnd) return;
    TeardownRenderer();
  }
  if (!g_swapchain && !SetupRenderer(sc)) return;
  if (!EnsureBuffers()) return;

  ID3D11RenderTargetView* oldRtv[D3D11_SIMULTANEOUS_RENDER_TARGET_COUNT] = {};
  ID3D11DepthStencilView* oldDsv = nullptr;
  if (g_api == Api::D3D11) g_ctx->OMGetRenderTargets(D3D11_SIMULTANEOUS_RENDER_TARGET_COUNT, oldRtv, &oldDsv);

  DrawImGuiFrame();
  FitDrawDataToBuffer(sc);

  if (g_api == Api::D3D11) {
    g_ctx->OMSetRenderTargets(1, &g_rtv11, nullptr);
    ImGui_ImplDX11_RenderDrawData(ImGui::GetDrawData());
    ID3D11Resource* bb = nullptr;
    g_rtv11->GetResource(&bb);
    CaptureIfRequested(bb);
    SafeRelease(bb);
    g_ctx->OMSetRenderTargets(D3D11_SIMULTANEOUS_RENDER_TARGET_COUNT, oldRtv, oldDsv);
    for (auto* r : oldRtv) if (r) r->Release();
    SafeRelease(oldDsv);
  } else {
    IDXGISwapChain3* sc3 = nullptr;
    if (FAILED(sc->QueryInterface(IID_PPV_ARGS(&sc3)))) return;
    UINT idx = sc3->GetCurrentBackBufferIndex();
    sc3->Release();
    if (idx >= g_wrapped.size()) return;
    g_on12->AcquireWrappedResources(&g_wrapped[idx], 1);
    g_ctx->OMSetRenderTargets(1, &g_rtv12[idx], nullptr);
    ImGui_ImplDX11_RenderDrawData(ImGui::GetDrawData());
    CaptureIfRequested(g_wrapped[idx]);
    g_ctx->OMSetRenderTargets(0, nullptr, nullptr);
    g_on12->ReleaseWrappedResources(&g_wrapped[idx], 1);
    g_ctx->Flush();
  }
  g_framesDrawn++;
}

static void BeforeResize(IDXGISwapChain* sc) {
  if (sc == g_swapchain) ReleaseBuffers();
}

// ---- detours ----
template <int N>
static HRESULT STDMETHODCALLTYPE PresentHook(IDXGISwapChain* sc, UINT sync, UINT flags) {
  if (t_depth++ == 0 && !(flags & DXGI_PRESENT_TEST)) OnPresent(sc);
  HRESULT hr = o_present[N](sc, sync, flags);
  t_depth--;
  return hr;
}
template <int N>
static HRESULT STDMETHODCALLTYPE Present1Hook(IDXGISwapChain1* sc, UINT sync, UINT flags,
                                              const DXGI_PRESENT_PARAMETERS* p) {
  if (t_depth++ == 0 && !(flags & DXGI_PRESENT_TEST)) OnPresent(sc);
  HRESULT hr = o_present1[N](sc, sync, flags, p);
  t_depth--;
  return hr;
}
template <int N>
static HRESULT STDMETHODCALLTYPE ResizeHook(IDXGISwapChain* sc, UINT n, UINT w, UINT h, DXGI_FORMAT f, UINT fl) {
  if (t_depth++ == 0) BeforeResize(sc);
  HRESULT hr = o_resize[N](sc, n, w, h, f, fl);
  t_depth--;
  return hr;
}
template <int N>
static HRESULT STDMETHODCALLTYPE Resize1Hook(IDXGISwapChain3* sc, UINT n, UINT w, UINT h, DXGI_FORMAT f, UINT fl,
                                             const UINT* masks, IUnknown* const* queues) {
  if (t_depth++ == 0) BeforeResize(sc);
  HRESULT hr = o_resize1[N](sc, n, w, h, f, fl, masks, queues);
  t_depth--;
  return hr;
}
template <int N>
static void STDMETHODCALLTYPE EclHook(ID3D12CommandQueue* q, UINT n, ID3D12CommandList* const* lists) {
  if (!g_queue.load() && q->GetDesc().Type == D3D12_COMMAND_LIST_TYPE_DIRECT) {
    ID3D12CommandQueue* expected = nullptr;
    q->AddRef();
    if (!g_queue.compare_exchange_strong(expected, q)) q->Release();
  }
  o_ecl[N](q, n, lists);
}

static PresentFn kPresentHooks[kSlots] = {PresentHook<0>, PresentHook<1>};
static Present1Fn kPresent1Hooks[kSlots] = {Present1Hook<0>, Present1Hook<1>};
static ResizeBuffersFn kResizeHooks[kSlots] = {ResizeHook<0>, ResizeHook<1>};
static ResizeBuffers1Fn kResize1Hooks[kSlots] = {Resize1Hook<0>, Resize1Hook<1>};
static ExecuteCmdListsFn kEclHooks[kSlots] = {EclHook<0>, EclHook<1>};

struct Targets {
  std::vector<void*> present, present1, resize, resize1, ecl;
};

static void AddUnique(std::vector<void*>& v, void* p) {
  if (!p) return;
  for (void* q : v)
    if (q == p) return;
  v.push_back(p);
}

static void** Vtbl(void* com) { return *reinterpret_cast<void***>(com); }

static void ReadSwapChain(IDXGISwapChain* sc, Targets& t) {
  AddUnique(t.present, Vtbl(sc)[kPresent]);
  AddUnique(t.resize, Vtbl(sc)[kResizeBuffers]);
  IDXGISwapChain3* sc3 = nullptr;
  if (SUCCEEDED(sc->QueryInterface(IID_PPV_ARGS(&sc3)))) {
    AddUnique(t.present, Vtbl(sc3)[kPresent]);
    AddUnique(t.resize, Vtbl(sc3)[kResizeBuffers]);
    AddUnique(t.present1, Vtbl(sc3)[kPresent1]);
    AddUnique(t.resize1, Vtbl(sc3)[kResizeBuffers1]);
    sc3->Release();
  }
}

static bool FindTargets(Targets& t) {
  WNDCLASSEXW wc{sizeof(wc), CS_HREDRAW | CS_VREDRAW, DefWindowProcW, 0, 0, GetModuleHandleW(nullptr)};
  wc.lpszClassName = L"JaceOneClientDummy";
  RegisterClassExW(&wc);
  HWND hwnd = CreateWindowExW(0, wc.lpszClassName, L"", WS_OVERLAPPEDWINDOW, 0, 0, 64, 64, nullptr, nullptr,
                              wc.hInstance, nullptr);
  if (!hwnd) return false;

  // D3D11
  {
    DXGI_SWAP_CHAIN_DESC sd{};
    sd.BufferCount = 2;
    sd.BufferDesc.Format = DXGI_FORMAT_R8G8B8A8_UNORM;
    sd.BufferUsage = DXGI_USAGE_RENDER_TARGET_OUTPUT;
    sd.OutputWindow = hwnd;
    sd.SampleDesc.Count = 1;
    sd.Windowed = TRUE;
    sd.SwapEffect = DXGI_SWAP_EFFECT_FLIP_DISCARD;
    IDXGISwapChain* sc = nullptr;
    ID3D11Device* dev = nullptr;
    ID3D11DeviceContext* ctx = nullptr;
    for (D3D_DRIVER_TYPE type : {D3D_DRIVER_TYPE_HARDWARE, D3D_DRIVER_TYPE_WARP}) {
      if (SUCCEEDED(D3D11CreateDeviceAndSwapChain(nullptr, type, nullptr, 0, nullptr, 0, D3D11_SDK_VERSION, &sd, &sc,
                                                  &dev, nullptr, &ctx)))
        break;
    }
    if (sc) ReadSwapChain(sc, t);
    SafeRelease(sc);
    SafeRelease(ctx);
    SafeRelease(dev);
  }

  // D3D12
  {
    IDXGIFactory4* factory = nullptr;
    ID3D12Device* dev = nullptr;
    ID3D12CommandQueue* q = nullptr;
    IDXGISwapChain1* sc = nullptr;
    if (SUCCEEDED(CreateDXGIFactory2(0, IID_PPV_ARGS(&factory)))) {
      if (FAILED(D3D12CreateDevice(nullptr, D3D_FEATURE_LEVEL_11_0, IID_PPV_ARGS(&dev)))) {
        IDXGIAdapter* warp = nullptr;
        if (SUCCEEDED(factory->EnumWarpAdapter(IID_PPV_ARGS(&warp))))
          D3D12CreateDevice(warp, D3D_FEATURE_LEVEL_11_0, IID_PPV_ARGS(&dev));
        SafeRelease(warp);
      }
      if (dev) {
        D3D12_COMMAND_QUEUE_DESC qd{D3D12_COMMAND_LIST_TYPE_DIRECT};
        if (SUCCEEDED(dev->CreateCommandQueue(&qd, IID_PPV_ARGS(&q)))) {
          AddUnique(t.ecl, Vtbl(q)[kExecuteCmdLists]);
          DXGI_SWAP_CHAIN_DESC1 sd{};
          sd.Width = 64;
          sd.Height = 64;
          sd.Format = DXGI_FORMAT_R8G8B8A8_UNORM;
          sd.SampleDesc.Count = 1;
          sd.BufferUsage = DXGI_USAGE_RENDER_TARGET_OUTPUT;
          sd.BufferCount = 2;
          sd.SwapEffect = DXGI_SWAP_EFFECT_FLIP_DISCARD;
          if (SUCCEEDED(factory->CreateSwapChainForHwnd(q, hwnd, &sd, nullptr, nullptr, &sc))) ReadSwapChain(sc, t);
        }
      }
    }
    SafeRelease(sc);
    SafeRelease(q);
    SafeRelease(dev);
    SafeRelease(factory);
  }

  DestroyWindow(hwnd);
  UnregisterClassW(wc.lpszClassName, wc.hInstance);
  return !t.present.empty();
}

template <typename Fn>
static void HookAll(const std::vector<void*>& targets, Fn* detours, Fn* originals) {
  for (size_t i = 0; i < targets.size() && i < kSlots; i++) {
    if (MH_CreateHook(targets[i], reinterpret_cast<void*>(detours[i]), reinterpret_cast<void**>(&originals[i])) ==
        MH_OK)
      g_hooked.push_back(targets[i]);
  }
}

bool InstallHooks() {
  Targets t;
  if (!FindTargets(t)) return false;
  if (MH_Initialize() != MH_OK) return false;
  HookAll(t.ecl, kEclHooks, o_ecl);
  HookAll(t.resize, kResizeHooks, o_resize);
  HookAll(t.resize1, kResize1Hooks, o_resize1);
  HookAll(t.present1, kPresent1Hooks, o_present1);
  HookAll(t.present, kPresentHooks, o_present);
  if (MH_CreateHook(reinterpret_cast<void*>(&SetCursorPos), reinterpret_cast<void*>(SetCursorPosHook),
                    reinterpret_cast<void**>(&o_setCursorPos)) == MH_OK)
    g_hooked.push_back(reinterpret_cast<void*>(&SetCursorPos));
  if (MH_CreateHook(reinterpret_cast<void*>(&ClipCursor), reinterpret_cast<void*>(ClipCursorHook),
                    reinterpret_cast<void**>(&o_clipCursor)) == MH_OK)
    g_hooked.push_back(reinterpret_cast<void*>(&ClipCursor));
  return MH_EnableHook(MH_ALL_HOOKS) == MH_OK;
}

void RemoveHooks() {
  // Ask the render thread to tear down ImGui on its next Present; give it up to 2 seconds.
  for (int i = 0; i < 200 && !g_rendererGone; i++) Sleep(10);
  MH_DisableHook(MH_ALL_HOOKS);
  Sleep(100);  // let any call already inside a detour finish
  if (!g_rendererGone) {
    TeardownRenderer();
    g_rendererGone = true;
  }
  MH_Uninitialize();
  if (auto* q = g_queue.exchange(nullptr)) q->Release();
}

}  // namespace jace
