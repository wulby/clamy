; Clamy Windows installer (NSIS) — bundles Java 27 runtime + Clamy.jar
SetCompressor /SOLID lzma
RequestExecutionLevel admin
Unicode true

!include "MUI2.nsh"
!define MUI_ABORTWARNING
!define MUI_ICON "assets\clamy.ico"
!define MUI_UNICON "assets\clamy.ico"
!define MUI_FINISHPAGE_RUN "$INSTDIR\Clamy.exe"
!define MUI_FINISHPAGE_RUN_TEXT "Launch Clamy"

!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "English"

Name "Clamy"
Caption "Clamy Setup"
OutFile "dist\Clamy-Setup.exe"
InstallDir "$PROGRAMFILES64\Clamy"
InstallDirRegKey HKLM "Software\Clamy" "InstallDir"

Section "Clamy (required)" SecMain
    SectionIn RO
    SetOutPath "$INSTDIR"
    File /r "staging-win\Clamy\*.*"

    CreateDirectory "$SMPROGRAMS\Clamy"
    CreateShortcut "$SMPROGRAMS\Clamy\Clamy.lnk" "$INSTDIR\Clamy.exe" "" "$INSTDIR\Clamy.exe" 0
    CreateShortcut "$SMPROGRAMS\Clamy\Uninstall Clamy.lnk" "$INSTDIR\Uninstall.exe" "" "$INSTDIR\Uninstall.exe" 0
    CreateShortcut "$DESKTOP\Clamy.lnk" "$INSTDIR\Clamy.exe" "" "$INSTDIR\Clamy.exe" 0

    WriteUninstaller "$INSTDIR\Uninstall.exe"
    WriteRegStr HKLM "Software\Clamy" "InstallDir" "$INSTDIR"
    WriteRegStr HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\Clamy" "DisplayName" "Clamy"
    WriteRegStr HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\Clamy" "DisplayVersion" "1.0.0"
    WriteRegStr HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\Clamy" "Publisher" "Clamy"
    WriteRegStr HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\Clamy" "DisplayIcon" "$INSTDIR\Clamy.exe"
    WriteRegStr HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\Clamy" "UninstallString" "$INSTDIR\Uninstall.exe"
    WriteRegDWORD HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\Clamy" "NoModify" 1
    WriteRegDWORD HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\Clamy" "NoRepair" 1
SectionEnd

Section "Uninstall"
    Delete "$DESKTOP\Clamy.lnk"
    Delete "$SMPROGRAMS\Clamy\Clamy.lnk"
    Delete "$SMPROGRAMS\Clamy\Uninstall Clamy.lnk"
    RMDir "$SMPROGRAMS\Clamy"
    RMDir /r "$INSTDIR"
    DeleteRegKey HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\Clamy"
    DeleteRegKey HKLM "Software\Clamy"
SectionEnd
