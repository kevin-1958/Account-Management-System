<#
  开机自启（无管理员权限时的备用方案）
  在「启动」文件夹放一个快捷方式，登录 Windows 后自动在后台启动服务。
  程序是 GUI 子系统，不会出现黑窗口；服务已在运行时再次启动会自动跳过。
  推荐优先使用 scripts\install-service.ps1（真正的 Windows 服务，无需登录）。
#>
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$exe = Join-Path $root 'TanboAccountServer.exe'
if (-not (Test-Path $exe)) { Write-Host "找不到 $exe" -ForegroundColor Red; Read-Host; exit 1 }

$startup = [Environment]::GetFolderPath('Startup')
$lnkPath = Join-Path $startup '团播账号管理系统.lnk'

$shell = New-Object -ComObject WScript.Shell
$lnk = $shell.CreateShortcut($lnkPath)
$lnk.TargetPath = $exe
$lnk.WorkingDirectory = $root
$lnk.WindowStyle = 7
$lnk.Description = '团播账号管理系统 后台服务'
$lnk.Save()

Write-Host "✅ 已添加开机自启：$lnkPath" -ForegroundColor Green
Write-Host '   下次登录 Windows 会自动后台启动，无黑窗口。'
Write-Host '   取消：删除上面这个快捷方式即可。'
Read-Host '按回车关闭窗口'
