; Xmusic for Windows — Graphical Setup Wizard (Inno Setup wrapper over Velopack)
; Allows the user to choose any writable installation folder while preserving
; Velopack incremental in-app auto-updates, desktop/Start Menu shortcuts, and single clean uninstall.

#ifndef MyAppVersion
  #define MyAppVersion "0.1.0"
#endif
#ifndef VelopackSetupExe
  #error "VelopackSetupExe preprocessor define is required"
#endif
#ifndef MyIconFile
  #define MyIconFile "..\src\Xmusic.App\Assets\Xmusic.ico"
#endif
#ifndef MyOutputDir
  #define MyOutputDir "..\build\dist"
#endif
#ifndef MyOutputBaseName
  #define MyOutputBaseName "Xmusic-Setup"
#endif

[Setup]
AppId={{8D6B2A1E-7A4E-4B1C-9A63-5E124F8C3D21}
AppName=Xmusic
AppVersion={#MyAppVersion}
AppPublisher=Xmusic
AppPublisherURL=https://github.com/startips/Xmusic
AppSupportURL=https://github.com/startips/Xmusic/issues
DefaultDirName={localappdata}\Xmusic
DisableWelcomePage=no
DisableDirPage=no
DirExistsWarning=no
DisableProgramGroupPage=yes
DisableReadyPage=no
PrivilegesRequired=lowest
Uninstallable=no
CreateAppDir=yes
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
WizardStyle=modern
SetupIconFile={#MyIconFile}
OutputDir={#MyOutputDir}
OutputBaseFilename={#MyOutputBaseName}
; Bundled Velopack Setup.exe is already compressed; store without re-compressing for fast launch & packaging.
Compression=none
SolidCompression=no

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"
#ifdef HasChineseIsl
Name: "chinesesimplified"; MessagesFile: "compiler:Languages\ChineseSimplified.isl"
#endif

[CustomMessages]
english.InstallingVelopack=Installing Xmusic into selected folder…
english.DirNotWritable=The selected folder is not writable without Administrator privileges.%n%nPlease choose a user-writable folder (for example D:\Xmusic or %LocalAppData%\Xmusic) so in-app auto-updates work smoothly.
english.VelopackFailed=Xmusic installation failed (exit code %1). Please verify the target folder is writable and no Xmusic instance is locked.
english.LaunchXmusic=Launch Xmusic
#ifdef HasChineseIsl
chinesesimplified.InstallingVelopack=正在安装 Xmusic 到指定文件夹…
chinesesimplified.DirNotWritable=所选文件夹没有写入权限。%n%n请选择一个当前用户可写的目录（例如 D:\Xmusic 或默认用户目录），以确保应用内自动更新正常生效。
chinesesimplified.VelopackFailed=Xmusic 安装失败（退出码 %1）。请确认目标目录可写且未占用，然后重试。
chinesesimplified.LaunchXmusic=立即启动 Xmusic
#endif

[Files]
Source: "{#VelopackSetupExe}"; DestDir: "{tmp}"; DestName: "Xmusic-Velopack-Setup.exe"; Flags: deleteafterinstall

[Run]
Filename: "{app}\current\Xmusic.exe"; Description: "{cm:LaunchXmusic}"; Flags: nowait postinstall skipifsilent

[Code]
function IsDirectoryWritable(DirPath: string): Boolean;
var
  TestDir: string;
  TestFile: string;
  CreatedDir: Boolean;
begin
  Result := False;
  TestDir := RemoveBackslashUnlessRoot(DirPath);
  if TestDir = '' then Exit;

  CreatedDir := False;
  if not DirExists(TestDir) then
  begin
    if not ForceDirectories(TestDir) then Exit;
    CreatedDir := True;
  end;

  TestFile := AddBackslash(TestDir) + '.xmusic_write_probe.tmp';
  if SaveStringToFile(TestFile, 'ok', False) then
  begin
    DeleteFile(TestFile);
    Result := True;
  end;

  if CreatedDir then
    RemoveDir(TestDir);
end;

function NextButtonClick(CurPageID: Integer): Boolean;
begin
  Result := True;
  if CurPageID = wpSelectDir then
  begin
    if not IsDirectoryWritable(WizardDirValue) then
    begin
      MsgBox(CustomMessage('DirNotWritable'), mbError, MB_OK);
      Result := False;
    end;
  end;
end;

procedure CurStepChanged(CurStep: TSetupStep);
var
  SetupExe: string;
  TargetDir: string;
  InstallArgs: string;
  ResultCode: Integer;
begin
  if CurStep = ssPostInstall then
  begin
    WizardForm.StatusLabel.Caption := CustomMessage('InstallingVelopack');
    SetupExe := ExpandConstant('{tmp}\Xmusic-Velopack-Setup.exe');
    TargetDir := RemoveBackslashUnlessRoot(ExpandConstant('{app}'));
    InstallArgs := '--installto "' + TargetDir + '" -s';

    if not Exec(SetupExe, InstallArgs, '', SW_HIDE, ewWaitUntilTerminated, ResultCode) then
    begin
      RaiseException('Failed to launch Velopack installer: ' + SysErrorMessage(ResultCode));
    end;

    if ResultCode <> 0 then
    begin
      RaiseException(FmtMessage(CustomMessage('VelopackFailed'), [IntToStr(ResultCode)]));
    end;
  end;
end;
