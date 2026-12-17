#include <windows.h>
#include <process.h>
#include <stdio.h>
#include <string.h>

static char *utf8(const wchar_t *w) {
    int n = WideCharToMultiByte(CP_UTF8, 0, w, -1, NULL, 0, NULL, NULL);
    char *s = (char *)malloc(n);
    WideCharToMultiByte(CP_UTF8, 0, w, -1, s, n, NULL, NULL);
    return s;
}

int WINAPI WinMain(HINSTANCE hInstance, HINSTANCE hPrev, LPSTR lpCmd, int nShow) {
    (void)hInstance; (void)hPrev; (void)lpCmd; (void)nShow;
    char exe[MAX_PATH * 2];
    if (!GetModuleFileNameA(NULL, exe, sizeof(exe))) return 1;
    char dir[MAX_PATH * 2];
    strncpy(dir, exe, sizeof(dir) - 1); dir[sizeof(dir) - 1] = 0;
    char *slash = strrchr(dir, '\\');
    if (slash) *(slash + 1) = 0; else dir[0] = 0;

    char javaw[MAX_PATH * 2], jar[MAX_PATH * 2];
    snprintf(javaw, sizeof(javaw), "%sruntime\\bin\\javaw.exe", dir);
    snprintf(jar, sizeof(jar), "%sClamy.jar", dir);
    if (GetFileAttributesA(javaw) == INVALID_FILE_ATTRIBUTES) {
        MessageBoxA(NULL, "Clamy's bundled Java runtime was not found next to Clamy.exe.\nPlease reinstall Clamy, or run it with Java 27 installed using Clamy.jar.",
                    "Clamy", MB_ICONERROR | MB_OK);
        return 1;
    }
    int argc = 0;
    LPWSTR *wargv = CommandLineToArgvW(GetCommandLineW(), &argc);
    char **argv = (char **)malloc(sizeof(char *) * (argc + 3));
    if (!wargv || !argv) return 1;
    argv[0] = javaw;
    argv[1] = "-jar";
    argv[2] = jar;
    for (int i = 1; i < argc; i++) argv[2 + i] = utf8(wargv[i]);
    argv[2 + argc] = NULL;
    /* run from the install folder so assets/ and the game folder resolve the same everywhere */
    SetCurrentDirectoryA(dir);
    intptr_t pid = _spawnv(_P_NOWAIT, javaw, (const char *const *)argv);
    if (pid < 0) {
        MessageBoxA(NULL, "Could not start Clamy (Java runtime failed to launch).\nTry reinstalling Clamy.", "Clamy", MB_ICONERROR | MB_OK);
        return 1;
    }
    return 0;
}
