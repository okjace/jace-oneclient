// JaceInjector - loads JaceOneClientBedrock.dll into Minecraft Bedrock Edition (Windows).
// It starts the game if it isn't running, waits for it, then asks the game to load the DLL
// (LoadLibraryW in a remote thread). GPL-3.0-or-later; see ../../LICENSE.
//
//   JaceInjector.exe                 uses JaceOneClientBedrock.dll from the same folder
//   JaceInjector.exe path\to\x.dll   uses that DLL
//   JaceInjector.exe --no-launch     don't start the game, only look for it
#include <windows.h>
#include <aclapi.h>
#include <sddl.h>
#include <shellapi.h>
#include <tlhelp32.h>

#include <cstdio>
#include <cwchar>
#include <string>

static const wchar_t* kGameExe = L"Minecraft.Windows.exe";
static const wchar_t* kDllName = L"JaceOneClientBedrock.dll";

static DWORD FindGame() {
  HANDLE snap = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0);
  if (snap == INVALID_HANDLE_VALUE) return 0;
  PROCESSENTRY32W pe{sizeof(pe)};
  DWORD pid = 0;
  for (BOOL ok = Process32FirstW(snap, &pe); ok; ok = Process32NextW(snap, &pe)) {
    if (_wcsicmp(pe.szExeFile, kGameExe) == 0) {
      pid = pe.th32ProcessID;
      break;
    }
  }
  CloseHandle(snap);
  return pid;
}

static bool AlreadyLoaded(DWORD pid) {
  HANDLE snap = CreateToolhelp32Snapshot(TH32CS_SNAPMODULE | TH32CS_SNAPMODULE32, pid);
  if (snap == INVALID_HANDLE_VALUE) return false;
  MODULEENTRY32W me{sizeof(me)};
  bool found = false;
  for (BOOL ok = Module32FirstW(snap, &me); ok; ok = Module32NextW(snap, &me)) {
    if (_wcsicmp(me.szModule, kDllName) == 0) {
      found = true;
      break;
    }
  }
  CloseHandle(snap);
  return found;
}

// Older (Microsoft Store / UWP) builds of the game run sandboxed and can only read files
// that "ALL APPLICATION PACKAGES" may read. Newer builds don't need this; it's harmless.
static void AllowAppPackages(const std::wstring& path) {
  PSID sid = nullptr;
  if (!ConvertStringSidToSidW(L"S-1-15-2-1", &sid)) return;
  PACL oldAcl = nullptr, newAcl = nullptr;
  PSECURITY_DESCRIPTOR sd = nullptr;
  if (GetNamedSecurityInfoW(path.c_str(), SE_FILE_OBJECT, DACL_SECURITY_INFORMATION, nullptr, nullptr, &oldAcl,
                            nullptr, &sd) == ERROR_SUCCESS) {
    EXPLICIT_ACCESSW ea{};
    ea.grfAccessPermissions = GENERIC_READ | GENERIC_EXECUTE;
    ea.grfAccessMode = GRANT_ACCESS;
    ea.grfInheritance = NO_INHERITANCE;
    ea.Trustee.TrusteeForm = TRUSTEE_IS_SID;
    ea.Trustee.TrusteeType = TRUSTEE_IS_WELL_KNOWN_GROUP;
    ea.Trustee.ptstrName = static_cast<LPWSTR>(sid);
    if (SetEntriesInAclW(1, &ea, oldAcl, &newAcl) == ERROR_SUCCESS)
      SetNamedSecurityInfoW(const_cast<LPWSTR>(path.c_str()), SE_FILE_OBJECT, DACL_SECURITY_INFORMATION, nullptr,
                            nullptr, newAcl, nullptr);
  }
  if (newAcl) LocalFree(newAcl);
  if (sd) LocalFree(sd);
  LocalFree(sid);
}

static bool Inject(DWORD pid, const std::wstring& dll) {
  HANDLE proc = OpenProcess(PROCESS_CREATE_THREAD | PROCESS_QUERY_INFORMATION | PROCESS_VM_OPERATION |
                                PROCESS_VM_WRITE | PROCESS_VM_READ,
                            FALSE, pid);
  if (!proc) {
    wprintf(L"Couldn't open the game (error %lu). Try running the injector as administrator.\n", GetLastError());
    return false;
  }
  size_t bytes = (dll.size() + 1) * sizeof(wchar_t);
  void* mem = VirtualAllocEx(proc, nullptr, bytes, MEM_COMMIT | MEM_RESERVE, PAGE_READWRITE);
  bool ok = false;
  if (mem && WriteProcessMemory(proc, mem, dll.c_str(), bytes, nullptr)) {
    auto loadLib = reinterpret_cast<LPTHREAD_START_ROUTINE>(
        GetProcAddress(GetModuleHandleW(L"kernel32.dll"), "LoadLibraryW"));
    HANDLE thread = CreateRemoteThread(proc, nullptr, 0, loadLib, mem, 0, nullptr);
    if (thread) {
      WaitForSingleObject(thread, 15000);
      DWORD code = 0;
      GetExitCodeThread(thread, &code);
      ok = code != 0;  // low 32 bits of the loaded module's address; 0 means LoadLibrary failed
      CloseHandle(thread);
      if (!ok) wprintf(L"The game couldn't load the DLL. Is it the 64-bit build, and is the file unblocked?\n");
    } else {
      wprintf(L"Couldn't start a thread in the game (error %lu).\n", GetLastError());
    }
  } else {
    wprintf(L"Couldn't write into the game's memory (error %lu).\n", GetLastError());
  }
  if (mem) VirtualFreeEx(proc, mem, 0, MEM_RELEASE);
  CloseHandle(proc);
  return ok;
}

static void PauseIfDoubleClicked() {
  DWORD list[2];
  if (GetConsoleProcessList(list, 2) <= 1) {  // our own console window: keep it open to read
    wprintf(L"\nPress Enter to close.");
    getwchar();
  }
}

int wmain(int argc, wchar_t** argv) {
  wprintf(L"Jace OneClient for Minecraft Bedrock - injector 0.1.0\n\n");
  std::wstring dll;
  bool launch = true;
  for (int i = 1; i < argc; i++) {
    if (wcscmp(argv[i], L"--no-launch") == 0) launch = false;
    else dll = argv[i];
  }
  if (dll.empty()) {
    wchar_t self[MAX_PATH * 2];
    GetModuleFileNameW(nullptr, self, MAX_PATH * 2);
    dll = self;
    dll = dll.substr(0, dll.find_last_of(L"\\/") + 1) + kDllName;
  }
  wchar_t full[MAX_PATH * 2];
  if (GetFullPathNameW(dll.c_str(), MAX_PATH * 2, full, nullptr)) dll = full;
  if (GetFileAttributesW(dll.c_str()) == INVALID_FILE_ATTRIBUTES) {
    wprintf(L"Can't find %ls\nPut JaceInjector.exe and %ls in the same folder.\n", dll.c_str(), kDllName);
    PauseIfDoubleClicked();
    return 2;
  }
  AllowAppPackages(dll);

  DWORD pid = FindGame();
  if (!pid && launch) {
    wprintf(L"Starting Minecraft...\n");
    ShellExecuteW(nullptr, L"open", L"minecraft:", nullptr, nullptr, SW_SHOWNORMAL);
    for (int i = 0; i < 120 && !pid; i++) {
      Sleep(1000);
      pid = FindGame();
    }
    if (pid) {
      wprintf(L"Waiting for the game to finish starting...\n");
      Sleep(8000);
    }
  }
  if (!pid) {
    wprintf(L"Minecraft Bedrock (%ls) isn't running. Start the game, then run this again.\n", kGameExe);
    PauseIfDoubleClicked();
    return 3;
  }
  if (AlreadyLoaded(pid)) {
    wprintf(L"Jace OneClient is already in the game. Press Right Shift in the game to open the menu.\n");
    PauseIfDoubleClicked();
    return 0;
  }
  wprintf(L"Loading Jace OneClient into the game (process %lu)...\n", pid);
  if (!Inject(pid, dll)) {
    PauseIfDoubleClicked();
    return 4;
  }
  wprintf(L"Done. Press Right Shift in the game to open the menu.\n");
  PauseIfDoubleClicked();
  return 0;
}
