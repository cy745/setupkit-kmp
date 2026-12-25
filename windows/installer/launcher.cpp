#include <windows.h>
#include <string>
#include <ctime>
#include <cstdio>
#include "brand.h"

using std::wstring;
static bool ordinary(const wstring& path, bool dir=false) {
    DWORD a=GetFileAttributesW(path.c_str());
    return a!=INVALID_FILE_ATTRIBUTES && !(a&FILE_ATTRIBUTE_REPARSE_POINT)
        && !!(a&FILE_ATTRIBUTE_DIRECTORY)==dir;
}
static bool read(const wstring& path, char (&buf)[256], DWORD sharing, long long* changed=nullptr) {
    if (!ordinary(path)) return false;
    HANDLE f=CreateFileW(path.c_str(),GENERIC_READ,sharing,nullptr,OPEN_EXISTING,
                         FILE_FLAG_OPEN_REPARSE_POINT,nullptr);
    if(f==INVALID_HANDLE_VALUE) return false;
    DWORD n=0;
    bool ok=ReadFile(f,buf,255,&n,nullptr) && n && n<255;
    FILETIME time{};
    if(changed && GetFileTime(f,nullptr,nullptr,&time)) {
        ULARGE_INTEGER ticks{};
        ticks.LowPart=time.dwLowDateTime;
        ticks.HighPart=time.dwHighDateTime;
        *changed=static_cast<long long>(ticks.QuadPart / 10000000)-11644473600LL;
    }
    CloseHandle(f);
    buf[n]=0;
    return ok;
}
static bool readState(const wstring& path, char (&buf)[256]) {
    // Maintenance replaces the selector atomically. Keep reading the old snapshot without blocking it.
    return read(path,buf,FILE_SHARE_READ|FILE_SHARE_DELETE);
}
struct Health {
    int phase=0, build=0;
    long long last=0, start1=0, start2=0, crash1=0, crash2=0;
    bool begin(int version,long long now,long long changed) {
        if(build!=version || last>now) *this=Health{};
        // Use the crash time, even when the player had been running for hours.
        if(phase==3 && changed>=last && changed<=now) last=changed;
        long long *first=phase==1 ? &start1 : &crash1;
        long long *second=phase==1 ? &start2 : &crash2;
        if(phase!=1) start1=start2=0;
        if(phase==1 || phase==3) {
            if(*first && now-*first<=(phase==1 ? 300 : 600)) return false;
            *first=*second;
            *second=last;
        }
        phase=1;
        last=now;
        build=version;
        return true;
    }
};
#define RECORD "{\"phase\":%d,\"build\":%d,\"last\":%lld,\"s1\":%lld,\"s2\":%lld,\"c1\":%lld,\"c2\":%lld}"
static bool save(const wstring& path,const Health& h) {
    char buf[256];
    int size=sprintf_s(buf,RECORD,h.phase,h.build,h.last,h.start1,h.start2,h.crash1,h.crash2);
    wstring tmp=path+L".new";
    HANDLE f=CreateFileW(tmp.c_str(),GENERIC_WRITE,0,nullptr,CREATE_ALWAYS,
                         FILE_ATTRIBUTE_NORMAL|FILE_FLAG_OPEN_REPARSE_POINT,nullptr);
    if(f==INVALID_HANDLE_VALUE) return false;
    DWORD n=0;
    bool ok=WriteFile(f,buf,size,&n,nullptr) && n==(DWORD)size;
    CloseHandle(f);
    return ok && MoveFileExW(tmp.c_str(),path.c_str(),MOVEFILE_REPLACE_EXISTING);
}
static bool spawn(const wstring& path,const wstring& cwd,const wstring& args,bool player) {
    if(!ordinary(path)) return false;
    STARTUPINFOW si{};
    si.cb=sizeof(si);
    PROCESS_INFORMATION pi{};
    wstring cmd=L"\""+path+L"\" "+args;
    if(!CreateProcessW(path.c_str(),cmd.data(),nullptr,nullptr,player,CREATE_UNICODE_ENVIRONMENT|CREATE_NO_WINDOW,
                       nullptr,cwd.c_str(),&si,&pi)) return false;
    CloseHandle(pi.hThread);
    CloseHandle(pi.hProcess);
    return true;
}
static void reveal(HWND window) {
    if((!IsIconic(window) || ShowWindowAsync(window,SW_RESTORE)) && SetForegroundWindow(window)) return;
    FLASHWINFO flash{sizeof(FLASHWINFO),window,FLASHW_TRAY,3,0};
    FlashWindowEx(&flash);
}
// The gate can also belong to maintenance. Only activate this installation's current player.
static BOOL CALLBACK activatePlayer(HWND window,LPARAM expected) {
    if(!IsWindowVisible(window) || GetWindow(window,GW_OWNER) ||
        (GetWindowLongPtrW(window,GWL_EXSTYLE)&(WS_EX_TOOLWINDOW|WS_EX_NOACTIVATE))) return TRUE;
    DWORD pid=0;
    GetWindowThreadProcessId(window,&pid);
    HANDLE process=OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION,FALSE,pid);
    if(!process) return TRUE;
    wchar_t path[MAX_PATH];
    DWORD length=MAX_PATH;
    bool match=QueryFullProcessImageNameW(process,0,path,&length) &&
        CompareStringOrdinal(path,-1,reinterpret_cast<LPCWSTR>(expected),-1,TRUE)==CSTR_EQUAL;
    CloseHandle(process);
    if(!match) return TRUE;
    reveal(window);
    return FALSE;
}
static bool launch() {
    wchar_t file[MAX_PATH];
    DWORD length=GetModuleFileNameW(nullptr,file,MAX_PATH);
    if(!length || length>=MAX_PATH) return false;
    wstring root(file);
    root.resize(root.rfind(L'\\'));
    wstring data=root+L"\\data", run=data+L"\\runtime.json";
    if(!ordinary(root,true)||!ordinary(data,true)) return false;
    char json[256], id[33]{};
    int build=0,prev=0,blocked=0;
    long long until;
    if(!readState(data+L"\\state.json",json) ||
        sscanf_s(json,"{\"current\":%d,\"previous\":%d,\"until\":%lld,\"blocked\":%d,\"id\":\"%32[0-9a-f]\"}",
                 &build,&prev,&until,&blocked,id,33u)!=5 || strlen(id)!=32 || build<=0) return false;
    wstring key(id,id+32);
    wstring versions=root+L"\\versions", dir=versions+L"\\"+std::to_wstring(build);
    SECURITY_ATTRIBUTES sa{sizeof(sa),nullptr,TRUE};
    wstring gateName=L"Local\\NativeDesktop."+key;
    HANDLE gate=CreateEventW(&sa,TRUE,FALSE,gateName.c_str());
    if(!gate) return false;
    if(GetLastError()==ERROR_ALREADY_EXISTS) {
        CloseHandle(gate);
        wstring player=dir+L"\\Player.exe";
        EnumWindows(activatePlayer,reinterpret_cast<LPARAM>(player.c_str()));
        return true;
    }
    Health h;
    long long changed=0;
    if(read(run,json,FILE_SHARE_READ,&changed) && sscanf_s(json,RECORD,&h.phase,&h.build,&h.last,&h.start1,&h.start2,
                                 &h.crash1,&h.crash2)!=7) h=Health{};
    const auto now=std::time(nullptr);
    if(ordinary(versions,true) && ordinary(dir,true) && h.begin(build,now,changed)) {
        if(!save(run,h)) return false;
        if(spawn(dir+L"\\Player.exe",data,key+L" "+std::to_wstring(ND_BUILD),true)) return true;
    }
    h.phase=4;
    h.build=build;
    if(!save(run,h)) return false;
    CloseHandle(gate);
    return spawn(root+L"\\Maintenance.exe",data,L"--recover "+std::to_wstring(build),false);
}
int WINAPI wWinMain(HINSTANCE,HINSTANCE,PWSTR,int) {
    if(launch()) return 0;
    MessageBoxW(nullptr,L"无法启动应用。请下载新版安装包，已有数据会保留。",ND_NAME,MB_ICONWARNING);
    return 1;
}
