<#
  在桌面创建「团播账号管理系统」快捷方式（指向本机 Web 界面）
  普通权限即可，不需要管理员
#>
$ErrorActionPreference = 'Continue'
$root = Split-Path -Parent $PSScriptRoot
$port = 19180
$cfgPath = Join-Path $root 'config.json'
if (Test-Path $cfgPath) {
  try { $port = [int](Get-Content $cfgPath -Raw -Encoding UTF8 | ConvertFrom-Json).port } catch { }
}

$desktop = [Environment]::GetFolderPath('Desktop')
$path = Join-Path $desktop '团播账号管理系统.url'
$content = @"
[InternetShortcut]
URL=http://127.0.0.1:$port/
IconFile=C:\Windows\System32\SHELL32.dll
IconIndex=13
"@
Set-Content -Path $path -Value $content -Encoding UTF8
Write-Host "✅ 已创建桌面快捷方式：$path" -ForegroundColor Green
Write-Host "   双击即可打开 http://127.0.0.1:$port/"
Read-Host '按回车关闭窗口'
