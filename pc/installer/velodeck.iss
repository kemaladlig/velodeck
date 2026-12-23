#ifndef MyAppVersion
  #define MyAppVersion "2.3.2"
#endif

[Setup]
AppId={{B7F2D9C4-4A81-4E53-9A20-58E2A64F9C01}
AppName=VeloDeck
AppVersion={#MyAppVersion}
AppVerName=VeloDeck v{#MyAppVersion}
AppPublisher=kemaladlig
AppPublisherURL=https://github.com/kemaladlig/velodeck
AppSupportURL=https://github.com/kemaladlig/velodeck/issues
DefaultDirName={localappdata}\Programs\VeloDeck
DefaultGroupName=VeloDeck
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
Compression=lzma2/normal
SolidCompression=yes
WizardStyle=modern
SetupIconFile=..\ui\icon.ico
UninstallDisplayIcon={app}\VeloDeck.exe
AppMutex=Local\VeloDeckAppMutex
CloseApplications=force
RestartApplications=yes
OutputDir=..\..\dist
OutputBaseFilename=VeloDeck-Setup-v{#MyAppVersion}

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"
Name: "turkish"; MessagesFile: "compiler:Languages\Turkish.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"
Name: "autostart"; Description: "Start VeloDeck minimized in the system tray at Windows sign-in"; GroupDescription: "Startup:"; Flags: unchecked
Name: "firewall"; Description: "Add Windows Firewall rules for VeloDeck (Private Wi-Fi network)"; GroupDescription: "Network & Drivers:"
Name: "vigembus"; Description: "Install ViGEmBus driver (for Steering Wheel & Xbox 360 Gamepad)"; GroupDescription: "Network & Drivers:"; Check: not IsViGEmInstalled

[Files]
Source: "..\..\dist\VeloDeck\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\VeloDeck"; Filename: "{app}\VeloDeck.exe"
Name: "{autodesktop}\VeloDeck"; Filename: "{app}\VeloDeck.exe"; Tasks: desktopicon

[Registry]
Root: HKCU; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueType: string; ValueName: "VeloDeck"; ValueData: """{app}\VeloDeck.exe"" --minimized"; Flags: uninsdeletevalue; Tasks: autostart

[Run]
Filename: "cmd.exe"; Parameters: "/c netsh advfirewall firewall delete rule name=""VeloDeck TCP"" >nul 2>&1 & netsh advfirewall firewall add rule name=""VeloDeck TCP"" dir=in action=allow protocol=TCP localport=8765 profile=private program=""{app}\VeloDeck.exe"" & netsh advfirewall firewall delete rule name=""VeloDeck UDP"" >nul 2>&1 & netsh advfirewall firewall add rule name=""VeloDeck UDP"" dir=in action=allow protocol=UDP localport=8766 profile=private program=""{app}\VeloDeck.exe"""; StatusMsg: "Configuring Windows Firewall rules..."; Flags: runhidden shellexec runascurrentuser waituntilterminated skipifsilent; Tasks: firewall
Filename: "msiexec.exe"; Parameters: "/i ""{app}\_internal\drivers\ViGEmBusSetup_x64.msi"" /passive"; StatusMsg: "Installing ViGEmBus virtual controller driver..."; Flags: shellexec runascurrentuser waituntilterminated skipifsilent; Tasks: vigembus; Check: ShouldInstallViGEm
Filename: "{app}\VeloDeck.exe"; Description: "{cm:LaunchProgram,VeloDeck}"; Flags: nowait postinstall skipifsilent
Filename: "{app}\VeloDeck.exe"; Flags: nowait skipifnotsilent

[UninstallRun]
Filename: "schtasks.exe"; Parameters: "/Delete /TN ""VeloDeck"" /F"; Flags: runhidden; RunOnceId: "RemoveVeloDeckTask"
Filename: "sc.exe"; Parameters: "stop VeloDeckUacHelper"; Flags: runhidden; RunOnceId: "StopVeloDeckUacSvc"
Filename: "sc.exe"; Parameters: "delete VeloDeckUacHelper"; Flags: runhidden; RunOnceId: "DeleteVeloDeckUacSvc"

[Code]
function IsViGEmInstalled(): Boolean;
begin
  Result := RegKeyExists(HKLM, 'SYSTEM\CurrentControlSet\Services\ViGEmBus');
end;

function ShouldInstallViGEm(): Boolean;
begin
  Result := (not IsViGEmInstalled()) and FileExists(ExpandConstant('{app}\_internal\drivers\ViGEmBusSetup_x64.msi'));
end;
