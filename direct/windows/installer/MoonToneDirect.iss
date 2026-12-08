#ifndef AppVersion
  #define AppVersion "0.4.3"
#endif
#ifndef PublishDir
  #define PublishDir "..\bin\Release\net10.0-windows10.0.20348.0\win-x64\publish"
#endif

[Setup]
AppId={{8F5A6E9E-2D4B-4F3A-9C1B-7E4A6D8F2B10}
AppName=MoonTone Direct
AppVersion={#AppVersion}
AppPublisher=MoonTone
DefaultDirName={autopf}\MoonTone Direct
DefaultGroupName=MoonTone Direct
PrivilegesRequired=admin
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
Compression=lzma2/ultra64
SolidCompression=yes
WizardStyle=modern
DisableProgramGroupPage=yes
OutputDir=..\bin\installer
OutputBaseFilename=MoonToneDirect-Setup-{#AppVersion}
SetupIconFile=..\AppIcon.ico
UninstallDisplayIcon={app}\MoonToneDirect.exe

[Languages]
Name: "chinesesimplified"; MessagesFile: "compiler:Languages\ChineseSimplified.isl"
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "创建桌面快捷方式"; GroupDescription: "附加任务:"; Flags: unchecked

[Files]
Source: "{#PublishDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{group}\MoonTone Direct"; Filename: "{app}\MoonToneDirect.exe"
Name: "{autodesktop}\MoonTone Direct"; Filename: "{app}\MoonToneDirect.exe"; Tasks: desktopicon

[Run]
Filename: "{app}\MoonToneDirect.exe"; Description: "启动 MoonTone Direct"; Flags: nowait postinstall skipifsilent; Check: not DriverNeedsReboot

[UninstallRun]
Filename: "{app}\MoonToneDirect.exe"; Parameters: "--uninstall-driver"; Flags: runhidden waituntilterminated; RunOnceId: "RemoveVirtualAudioDriver"

[Code]
var
  RestartRequired: Boolean;

function DriverNeedsReboot: Boolean;
begin
  Result := RestartRequired;
end;

function NeedRestart: Boolean;
begin
  Result := RestartRequired;
end;

procedure CurStepChanged(CurStep: TSetupStep);
var
  ResultCode: Integer;
begin
  if CurStep = ssPostInstall then
  begin
    RestartRequired := False;
    WizardForm.StatusLabel.Caption := '正在配置音频驱动…';
    if Exec(ExpandConstant('{app}\MoonToneDirect.exe'), '--install-driver',
            ExpandConstant('{app}'), SW_HIDE, ewWaitUntilTerminated, ResultCode) then
    begin
      if ResultCode = 3010 then
        RestartRequired := True;
    end;
  end;
end;
