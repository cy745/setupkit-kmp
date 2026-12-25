// Test-only process. No fault trigger or test switch is linked into the player.
#include <windows.h>
#include <cassert>
#include <cstring>

static bool minimized, allowRestore, allowForeground;
static int restores, foregrounds, flashes;
static HWND target=GetDesktopWindow();
static BOOL testRestore(HWND window, int mode) {
    assert(window==target && mode==SW_RESTORE);
    ++restores;
    return allowRestore;
}
static BOOL testForeground(HWND window) {
    assert(window==target);
    ++foregrounds;
    return allowForeground;
}
static BOOL testFlash(FLASHWINFO* info) {
    assert(info->hwnd==target && info->dwFlags==FLASHW_TRAY && info->uCount==3);
    ++flashes;
    return FALSE;
}

// Run the real replacement at the exact point where the launcher's selector handle is open.
static bool switching=false;
static BOOL testRead(HANDLE file, LPVOID buf, DWORD size, LPDWORD count, LPOVERLAPPED async) {
    if(switching) {
        switching=false;
        assert(ReplaceFileW(L"selector.test",L"next.test",nullptr,0,nullptr,nullptr));
    }
    return ReadFile(file,buf,size,count,async);
}
#define ReadFile testRead
#define IsIconic(window) minimized
#define ShowWindowAsync testRestore
#define SetForegroundWindow testForeground
#define FlashWindowEx testFlash
#include "launcher.cpp"
#undef FlashWindowEx
#undef SetForegroundWindow
#undef ShowWindowAsync
#undef IsIconic
#undef ReadFile
#include "session.h"

static void checkReveal(bool iconic,bool restore,bool foreground) {
    minimized=iconic;
    allowRestore=restore;
    allowForeground=foreground;
    restores=foregrounds=flashes=0;
    reveal(target);
    assert(restores==int(iconic));
    assert(foregrounds==int(!iconic || restore));
    assert(flashes==int((iconic && !restore) || !foreground));
}
static void writeSelector(const wchar_t* path,const char* value) {
    HANDLE f=CreateFileW(path,GENERIC_WRITE,0,nullptr,CREATE_NEW,FILE_ATTRIBUTE_NORMAL,nullptr);
    DWORD n=0;
    assert(f!=INVALID_HANDLE_VALUE && WriteFile(f,value,3,&n,nullptr) && n==3);
    assert(CloseHandle(f));
}
static void checkSwitch() {
    writeSelector(L"selector.test","101");
    writeSelector(L"next.test","102");
    char buf[256];
    switching=true;
    assert(readState(L"selector.test",buf) && !switching && !strcmp(buf,"101"));
    assert(readState(L"selector.test",buf) && !strcmp(buf,"102"));
    assert(DeleteFileW(L"selector.test"));
}
int wmain() {
    checkSwitch();
    checkReveal(true,true,true);
    checkReveal(false,true,true);
    checkReveal(true,false,true);
    checkReveal(true,true,false);
    checkReveal(false,true,false);
    Health h{};
    assert(h.begin(1,100,0) && h.begin(1,101,0) && h.begin(1,102,0));
    assert(!h.begin(1,400,0));
    assert(h.begin(1,401,0));
    h.phase=2; // a previous process was closed externally after presentation
    assert(h.begin(1,402,0) && !h.start1 && !h.start2 && !h.crash2);
    for(int n=0;n<2;++n) {
        h.phase=3;
        assert(h.begin(1,2000+n,1999+n));
    }
    h.phase=3;
    assert(!h.begin(1,2599,2598));
    assert(h.begin(1,2600,2598));
    assert(h.begin(2,2601,2600) && !h.crash2);
    assert(h.begin(2,100,0) && !h.start2);
    return 0;
}
