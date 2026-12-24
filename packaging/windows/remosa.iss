; Remosa's installer for Windows, built with Inno Setup 6 (ISCC.exe, which GitHub's Windows runners have):
;
;   ISCC /DVersion=2.0.0 /DSource=C:\path\to\remosa.exe /DOutputDir=C:\path\to\dist ^
;        /DOutputName=remosa-v2.0.0-windows-x86_64-setup packaging\windows\remosa.iss
;
; It installs for the person who runs it only, so there is no administrator prompt, and it puts Remosa
; in the Start menu and in "Apps" with an uninstaller. Starting at sign-in is offered, and on by default,
; since a phone can only use a Remosa that is running.
;
; Typing on Windows' sign-in screen, where the PIN or password goes, takes a service, and a service takes an
; administrator. That one part is done by Remosa itself (remosa.exe --install-sign-in), started with an administrator's
; rights, so Windows asks once. Saying no leaves everything else working, and the page with the QR code can turn it on
; or off later. It is not touched by an update that Remosa starts itself, which must not ask anybody anything.

#ifndef Version
  #define Version "0.0.0"
#endif
#ifndef Source
  #define Source "..\..\target\release\remosa.exe"
#endif
#ifndef OutputDir
  #define OutputDir "..\..\dist"
#endif
#ifndef OutputName
  #define OutputName "remosa-setup"
#endif

#define AppName "Remosa"
#define AppExe "remosa.exe"
; The service that types on the sign-in screen, as Windows knows it (see crates/remosa-signin).
#define SignInService "RemosaSignIn"
; The key Windows reads at sign-in. The program writes the same entry when "Start with Windows" is switched on in its menu.
; "--background" is what it is started with then: quietly, with no page opening by itself.
#define RunKey "Software\Microsoft\Windows\CurrentVersion\Run"

[Setup]
; A fixed id: it is how a newer installer knows the older install is the same program, and replaces it.
AppId={{B2D7A0E5-93C4-4F1B-8E66-5A1C0F7D2E98}
AppName={#AppName}
AppVersion={#Version}
AppVerName={#AppName} {#Version}
VersionInfoVersion={#Version}
VersionInfoDescription={#AppName} setup
AppPublisher={#AppName}
DefaultDirName={autopf}\{#AppName}
DisableDirPage=yes
DisableProgramGroupPage=yes
DisableReadyPage=yes
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
OutputDir={#OutputDir}
OutputBaseFilename={#OutputName}
SetupIconFile=..\icons\remosa.ico
UninstallDisplayIcon={app}\{#AppExe}
UninstallDisplayName={#AppName}
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "autostart"; Description: "Start Remosa when I sign in to Windows"; GroupDescription: "Options:"
Name: "signin"; Description: "Let my phone type on the Windows sign-in screen (asks for an administrator)"; GroupDescription: "Options:"

[Files]
Source: "{#Source}"; DestDir: "{app}"; DestName: "{#AppExe}"; Flags: ignoreversion
Source: "..\..\LICENSE"; DestDir: "{app}"; Flags: ignoreversion

[Icons]
Name: "{autoprograms}\{#AppName}"; Filename: "{app}\{#AppExe}"

[Registry]
Root: HKCU; Subkey: "{#RunKey}"; ValueType: string; ValueName: "{#AppName}"; ValueData: """{app}\{#AppExe}"" --background"; Tasks: autostart

[Run]
; The first start shows the page with the QR code. Not run by a silent install, which has nobody to show it to.
Filename: "{app}\{#AppExe}"; Description: "Open Remosa and show the QR code"; Flags: nowait postinstall skipifsilent
; An update that Remosa started itself (it passes /RELAUNCH=1) ends with the new program running again, quietly, as
; the old one was.
Filename: "{app}\{#AppExe}"; Parameters: "--background"; Flags: nowait skipifdoesntexist; Check: StartedByUpdate

[Code]
{ Remosa has no window to ask to close, so it is asked to quit the way its own menu does. }
procedure StopRunningRemosa();
var
  ResultCode: Integer;
  Exe: String;
begin
  Exe := ExpandConstant('{app}\{#AppExe}');
  if FileExists(Exe) then
    Exec(Exe, '--quit', '', SW_HIDE, ewWaitUntilTerminated, ResultCode);
end;

{ Runs Remosa with an administrator's rights, which Windows asks for, and waits for it to end. A "no" is not an
  error: what it is for can be turned on later. Remosa itself says what went wrong, if something did. }
procedure RunAsAdministrator(Parameters: String);
var
  ResultCode: Integer;
begin
  if not ShellExec('runas', ExpandConstant('{app}\{#AppExe}'), Parameters, '', SW_SHOWNORMAL, ewWaitUntilTerminated, ResultCode) then
    Log('Not run as an administrator: ' + SysErrorMessage(ResultCode));
end;

function SignInServiceInstalled(): Boolean;
begin
  Result := RegKeyExists(HKEY_LOCAL_MACHINE, 'SYSTEM\CurrentControlSet\Services\{#SignInService}');
end;

procedure CurStepChanged(CurStep: TSetupStep);
begin
  if (CurStep = ssPostInstall) and WizardIsTaskSelected('signin') and not WizardSilent() then
    RunAsAdministrator('--install-sign-in');
end;

{ True when Remosa itself ran this installer to update, with /RELAUNCH=1 on the command line. }
function StartedByUpdate(): Boolean;
begin
  Result := ExpandConstant('{param:RELAUNCH|0}') = '1';
end;

function PrepareToInstall(var NeedsRestart: Boolean): String;
begin
  StopRunningRemosa();
  Result := '';
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
begin
  if CurUninstallStep = usUninstall then
  begin
    StopRunningRemosa();
    if SignInServiceInstalled() then
      if UninstallSilent() then
        RunAsAdministrator('--remove-sign-in --quiet')
      else
        RunAsAdministrator('--remove-sign-in');
    { Whether the installer or the program made the entry that starts Remosa at sign-in, it goes. }
    RegDeleteValue(HKEY_CURRENT_USER, '{#RunKey}', '{#AppName}');
  end;
end;
