#pragma once
#include <windows.h>
#include <wchar.h>
// Compiled into the player via cinterop. The session event lives until process exit.
// runtime.json always starts with {"phase":0,...}. Change just that digit in place.
#include <stdio.h>
static HANDLE nd_health = INVALID_HANDLE_VALUE;
static LPTOP_LEVEL_EXCEPTION_FILTER nd_prior;
static void nd_phase(int phase) {
    DWORD n;
    char digit = (char)('0'+phase);
    if (nd_health != INVALID_HANDLE_VALUE && SetFilePointer(nd_health,9,NULL,FILE_BEGIN)==9)
        WriteFile(nd_health,&digit,1,&n,NULL);
}
static LONG WINAPI nd_exception(EXCEPTION_POINTERS *e) {
    nd_phase(3);
    return nd_prior ? nd_prior(e) : EXCEPTION_CONTINUE_SEARCH;
}
static int nd_begin(const wchar_t *gate) {
    return OpenEventW(SYNCHRONIZE,FALSE,gate)!=NULL;
}
static int nd_live(const wchar_t *path) {
    nd_health=CreateFileW(path,GENERIC_WRITE,FILE_SHARE_READ,NULL,OPEN_EXISTING,
                          FILE_FLAG_OPEN_REPARSE_POINT,NULL);
    if(nd_health==INVALID_HANDLE_VALUE) return 0;
    nd_phase(2);
    nd_prior=SetUnhandledExceptionFilter(nd_exception);
    return 1;
}
static int nd_install(const wchar_t *file, int build, const wchar_t *sha) {
    STARTUPINFOW si = {0};
    PROCESS_INFORMATION pi = {0};
    wchar_t args[180];
    si.cb=sizeof(si);
    swprintf(args,180,L"Maintenance.exe --apply %lu %d %ls",GetCurrentProcessId(),build,sha);
    if(!CreateProcessW(file,args,NULL,NULL,FALSE,0,NULL,NULL,&si,&pi)) return 0;
    CloseHandle(pi.hThread);
    CloseHandle(pi.hProcess);
    return 1;
}
