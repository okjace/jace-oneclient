// CI smoke test: acts like a game (a window drawing with D3D11 or D3D12 on the WARP software
// renderer), loads the Jace OneClient DLL into itself, and checks that the overlay hooks
// Present, survives a window resize and draws its menu and HUD editor. Saves screenshots.
//   JaceSmokeTest.exe <dll> d3d11|d3d12 <screenshot prefix>
#include <windows.h>
#include <d3d11_1.h>
#include <d3d12.h>
#include <dxgi1_4.h>

#include <cstdio>
#include <cwchar>
#include <string>
#include <utility>

using ReadyFn = int (*)();
using FramesFn = long (*)();
using RendererFn = const char* (*)();
using OpenFn = void (*)(int);
using CaptureFn = void (*)(const wchar_t*);

static UINT g_w = 1280, g_h = 720;
static const float kSky[4] = {0.47f, 0.65f, 1.0f, 1.0f};
static const float kGrass[4] = {0.36f, 0.62f, 0.25f, 1.0f};

static void Pump() {
  MSG m;
  while (PeekMessageW(&m, nullptr, 0, 0, PM_REMOVE)) {
    TranslateMessage(&m);
    DispatchMessageW(&m);
  }
}

static bool Exists(const std::wstring& p) { return GetFileAttributesW(p.c_str()) != INVALID_FILE_ATTRIBUTES; }

struct Dll {
  ReadyFn ready;
  FramesFn frames;
  RendererFn renderer;
  OpenFn open;
  CaptureFn capture;
};

static bool LoadDll(const wchar_t* path, Dll& d) {
  HMODULE m = LoadLibraryW(path);
  if (!m) {
    wprintf(L"LoadLibrary failed: %lu\n", GetLastError());
    return false;
  }
  d.ready = reinterpret_cast<ReadyFn>(GetProcAddress(m, "JaceReady"));
  d.frames = reinterpret_cast<FramesFn>(GetProcAddress(m, "JaceFramesDrawn"));
  d.renderer = reinterpret_cast<RendererFn>(GetProcAddress(m, "JaceRenderer"));
  d.open = reinterpret_cast<OpenFn>(GetProcAddress(m, "JaceTestOpen"));
  d.capture = reinterpret_cast<CaptureFn>(GetProcAddress(m, "JaceTestCapture"));
  if (!d.ready || !d.frames || !d.renderer || !d.open || !d.capture) {
    wprintf(L"DLL exports missing\n");
    return false;
  }
  for (int i = 0; i < 1000 && !d.ready(); i++) {
    Pump();
    Sleep(10);
  }
  if (!d.ready()) {
    wprintf(L"DLL never finished installing its hooks\n");
    return false;
  }
  return true;
}

// The script the "game" follows; sets resize when the window was resized, returns false when done.
static bool Script(int frame, Dll& d, const std::wstring& prefix, HWND hwnd, bool& resize) {
  resize = false;
  if (frame == 40) d.open(1);  // menu
  if (frame == 90) d.capture((prefix + L"-menu.bmp").c_str());
  if (frame == 110) {
    g_w = 1600;
    g_h = 900;
    RECT r{0, 0, (LONG)g_w, (LONG)g_h};
    AdjustWindowRect(&r, WS_OVERLAPPEDWINDOW, FALSE);
    SetWindowPos(hwnd, nullptr, 0, 0, r.right - r.left, r.bottom - r.top, SWP_NOMOVE | SWP_NOZORDER);
    resize = true;
  }
  if (frame == 130) d.open(2);  // HUD editor
  if (frame == 170) d.capture((prefix + L"-hud-editor.bmp").c_str());
  if (frame == 190) d.open(0);
  if (frame == 220) d.capture((prefix + L"-hud.bmp").c_str());
  return frame < 240;
}

static int RunD3D11(HWND hwnd, const wchar_t* dllPath, const std::wstring& prefix) {
  DXGI_SWAP_CHAIN_DESC sd{};
  sd.BufferCount = 2;
  sd.BufferDesc.Width = g_w;
  sd.BufferDesc.Height = g_h;
  sd.BufferDesc.Format = DXGI_FORMAT_R8G8B8A8_UNORM;
  sd.BufferUsage = DXGI_USAGE_RENDER_TARGET_OUTPUT;
  sd.OutputWindow = hwnd;
  sd.SampleDesc.Count = 1;
  sd.Windowed = TRUE;
  sd.SwapEffect = DXGI_SWAP_EFFECT_FLIP_DISCARD;
  IDXGISwapChain* sc = nullptr;
  ID3D11Device* dev = nullptr;
  ID3D11DeviceContext* ctx = nullptr;
  if (FAILED(D3D11CreateDeviceAndSwapChain(nullptr, D3D_DRIVER_TYPE_WARP, nullptr, 0, nullptr, 0, D3D11_SDK_VERSION,
                                           &sd, &sc, &dev, nullptr, &ctx))) {
    wprintf(L"D3D11 device failed\n");
    return 10;
  }
  ID3D11DeviceContext1* ctx1 = nullptr;
  ctx->QueryInterface(IID_PPV_ARGS(&ctx1));
  Dll d{};
  if (!LoadDll(dllPath, d)) return 11;
  ID3D11RenderTargetView* rtv = nullptr;
  for (int f = 0;; f++) {
    Pump();
    bool resize = false;
    if (!Script(f, d, prefix, hwnd, resize)) break;
    if (resize) {
      if (rtv) rtv->Release();
      rtv = nullptr;
      ctx->ClearState();
      if (FAILED(sc->ResizeBuffers(0, g_w, g_h, DXGI_FORMAT_UNKNOWN, 0))) {
        wprintf(L"ResizeBuffers failed (the overlay kept a buffer?)\n");
        return 12;
      }
    }
    if (!rtv) {
      ID3D11Texture2D* bb = nullptr;
      sc->GetBuffer(0, IID_PPV_ARGS(&bb));
      dev->CreateRenderTargetView(bb, nullptr, &rtv);
      bb->Release();
    }
    ctx->ClearRenderTargetView(rtv, kSky);
    if (ctx1) {
      D3D11_RECT ground{0, (LONG)(g_h * 0.68f), (LONG)g_w, (LONG)g_h};
      ctx1->ClearView(rtv, kGrass, &ground, 1);
    }
    ctx->OMSetRenderTargets(1, &rtv, nullptr);
    sc->Present(1, 0);
  }
  wprintf(L"renderer: %hs, frames drawn by overlay: %ld\n", d.renderer(), d.frames());
  return d.frames() > 200 ? 0 : 13;
}

static int RunD3D12(HWND hwnd, const wchar_t* dllPath, const std::wstring& prefix) {
  IDXGIFactory4* factory = nullptr;
  if (FAILED(CreateDXGIFactory2(0, IID_PPV_ARGS(&factory)))) return 20;
  IDXGIAdapter* warp = nullptr;
  factory->EnumWarpAdapter(IID_PPV_ARGS(&warp));
  ID3D12Device* dev = nullptr;
  if (FAILED(D3D12CreateDevice(warp, D3D_FEATURE_LEVEL_11_0, IID_PPV_ARGS(&dev)))) {
    wprintf(L"D3D12 device failed\n");
    return 21;
  }
  D3D12_COMMAND_QUEUE_DESC qd{D3D12_COMMAND_LIST_TYPE_DIRECT};
  ID3D12CommandQueue* queue = nullptr;
  dev->CreateCommandQueue(&qd, IID_PPV_ARGS(&queue));
  const UINT kBuffers = 3;
  DXGI_SWAP_CHAIN_DESC1 sd{};
  sd.Width = g_w;
  sd.Height = g_h;
  sd.Format = DXGI_FORMAT_R8G8B8A8_UNORM;
  sd.SampleDesc.Count = 1;
  sd.BufferUsage = DXGI_USAGE_RENDER_TARGET_OUTPUT;
  sd.BufferCount = kBuffers;
  sd.SwapEffect = DXGI_SWAP_EFFECT_FLIP_DISCARD;
  IDXGISwapChain1* sc1 = nullptr;
  if (FAILED(factory->CreateSwapChainForHwnd(queue, hwnd, &sd, nullptr, nullptr, &sc1))) return 22;
  IDXGISwapChain3* sc = nullptr;
  sc1->QueryInterface(IID_PPV_ARGS(&sc));
  D3D12_DESCRIPTOR_HEAP_DESC hd{D3D12_DESCRIPTOR_HEAP_TYPE_RTV, kBuffers};
  ID3D12DescriptorHeap* heap = nullptr;
  dev->CreateDescriptorHeap(&hd, IID_PPV_ARGS(&heap));
  UINT inc = dev->GetDescriptorHandleIncrementSize(D3D12_DESCRIPTOR_HEAP_TYPE_RTV);
  ID3D12Resource* buffers[kBuffers] = {};
  auto makeRtvs = [&] {
    for (UINT i = 0; i < kBuffers; i++) {
      sc->GetBuffer(i, IID_PPV_ARGS(&buffers[i]));
      D3D12_CPU_DESCRIPTOR_HANDLE h = heap->GetCPUDescriptorHandleForHeapStart();
      h.ptr += i * inc;
      dev->CreateRenderTargetView(buffers[i], nullptr, h);
    }
  };
  makeRtvs();
  ID3D12CommandAllocator* alloc = nullptr;
  dev->CreateCommandAllocator(D3D12_COMMAND_LIST_TYPE_DIRECT, IID_PPV_ARGS(&alloc));
  ID3D12GraphicsCommandList* list = nullptr;
  dev->CreateCommandList(0, D3D12_COMMAND_LIST_TYPE_DIRECT, alloc, nullptr, IID_PPV_ARGS(&list));
  list->Close();
  ID3D12Fence* fence = nullptr;
  dev->CreateFence(0, D3D12_FENCE_FLAG_NONE, IID_PPV_ARGS(&fence));
  UINT64 fv = 0;
  HANDLE ev = CreateEventW(nullptr, FALSE, FALSE, nullptr);
  auto waitIdle = [&] {
    queue->Signal(fence, ++fv);
    if (fence->GetCompletedValue() < fv) {
      fence->SetEventOnCompletion(fv, ev);
      WaitForSingleObject(ev, 5000);
    }
  };

  Dll d{};
  if (!LoadDll(dllPath, d)) return 23;
  for (int f = 0;; f++) {
    Pump();
    bool resize = false;
    if (!Script(f, d, prefix, hwnd, resize)) break;
    if (resize) {
      waitIdle();
      for (auto*& b : buffers) {
        b->Release();
        b = nullptr;
      }
      if (FAILED(sc->ResizeBuffers(0, g_w, g_h, DXGI_FORMAT_UNKNOWN, 0))) {
        wprintf(L"ResizeBuffers failed (the overlay kept a buffer?)\n");
        return 24;
      }
      makeRtvs();
    }
    UINT idx = sc->GetCurrentBackBufferIndex();
    alloc->Reset();
    list->Reset(alloc, nullptr);
    D3D12_RESOURCE_BARRIER b{};
    b.Type = D3D12_RESOURCE_BARRIER_TYPE_TRANSITION;
    b.Transition.pResource = buffers[idx];
    b.Transition.Subresource = D3D12_RESOURCE_BARRIER_ALL_SUBRESOURCES;
    b.Transition.StateBefore = D3D12_RESOURCE_STATE_PRESENT;
    b.Transition.StateAfter = D3D12_RESOURCE_STATE_RENDER_TARGET;
    list->ResourceBarrier(1, &b);
    D3D12_CPU_DESCRIPTOR_HANDLE h = heap->GetCPUDescriptorHandleForHeapStart();
    h.ptr += idx * inc;
    list->ClearRenderTargetView(h, kSky, 0, nullptr);
    D3D12_RECT ground{0, (LONG)(g_h * 0.68f), (LONG)g_w, (LONG)g_h};
    list->ClearRenderTargetView(h, kGrass, 1, &ground);
    std::swap(b.Transition.StateBefore, b.Transition.StateAfter);
    list->ResourceBarrier(1, &b);
    list->Close();
    ID3D12CommandList* lists[] = {list};
    queue->ExecuteCommandLists(1, lists);
    sc->Present(1, 0);
    waitIdle();
  }
  wprintf(L"renderer: %hs, frames drawn by overlay: %ld\n", d.renderer(), d.frames());
  return d.frames() > 200 ? 0 : 25;
}

int wmain(int argc, wchar_t** argv) {
  if (argc < 4) {
    wprintf(L"usage: JaceSmokeTest <dll> d3d11|d3d12 <screenshot prefix>\n");
    return 1;
  }
  WNDCLASSEXW wc{sizeof(wc), CS_HREDRAW | CS_VREDRAW, DefWindowProcW, 0, 0, GetModuleHandleW(nullptr)};
  wc.hCursor = LoadCursorW(nullptr, IDC_ARROW);
  wc.lpszClassName = L"JaceSmokeGame";
  RegisterClassExW(&wc);
  RECT r{0, 0, (LONG)g_w, (LONG)g_h};
  AdjustWindowRect(&r, WS_OVERLAPPEDWINDOW, FALSE);
  HWND hwnd = CreateWindowExW(0, wc.lpszClassName, L"Minecraft (smoke test)", WS_OVERLAPPEDWINDOW, 50, 50,
                              r.right - r.left, r.bottom - r.top, nullptr, nullptr, wc.hInstance, nullptr);
  ShowWindow(hwnd, SW_SHOW);
  std::wstring mode = argv[2], prefix = argv[3];
  int rc = mode == L"d3d12" ? RunD3D12(hwnd, argv[1], prefix) : RunD3D11(hwnd, argv[1], prefix);
  if (rc == 0) {
    for (const wchar_t* s : {L"-menu.bmp", L"-hud-editor.bmp", L"-hud.bmp"}) {
      if (!Exists(prefix + s)) {
        wprintf(L"missing screenshot %ls%ls\n", prefix.c_str(), s);
        rc = 30;
      }
    }
  }
  wprintf(rc == 0 ? L"PASS (%ls)\n" : L"FAIL (%ls) code %d\n", mode.c_str(), rc);
  fflush(stdout);
  ExitProcess(static_cast<UINT>(rc));
}
