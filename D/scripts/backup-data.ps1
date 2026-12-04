<#
  额外备份：把服务端数据（data\db.json 与最近备份）复制到指定目录，按时间戳命名。
  服务自身每小时会在 data\backups 里做滚动备份，本脚本适合再存一份到网盘/移动硬盘。

  手动： .\backup-data.ps1 -Dest "D:\团播备份"
  每天自动：.\backup-data.ps1 -Dest "D:\团播备份" -RegisterTask
#>
param(
  [string]$Dest = (Join-Path ([Environment]::GetFolderPath('MyDocuments')) '团播账号备份'),
  [switch]$RegisterTask,
  [switch]$Quiet
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$data = Join-Path $root 'data'

if ($RegisterTask) {
  $arg = "-NoProfile -ExecutionPolicy Bypass -File `"$PSCommandPath`" -Dest `"$Dest`" -Quiet"
  $action = New-ScheduledTaskAction -Execute 'powershell.exe' -Argument $arg
  $trigger = New-ScheduledTaskTrigger -Daily -At '03:00'
  Register-ScheduledTask -TaskName '团播账号管理系统-每日备份' -Action $action -Trigger $trigger -Description '每天 03:00 备份团播账号数据' -Force | Out-Null
  Write-Host "✅ 已注册每日 03:00 自动备份任务：团播账号管理系统-每日备份" -ForegroundColor Green
  if (-not $Quiet) { Read-Host '按回车关闭窗口' }
  exit 0
}

if (-not (Test-Path (Join-Path $data 'db.json'))) {
  Write-Host "找不到数据文件：$data\db.json" -ForegroundColor Red
  if (-not $Quiet) { Read-Host '按回车关闭窗口' }
  exit 1
}

New-Item -ItemType Directory -Force -Path $Dest | Out-Null
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$target = Join-Path $Dest "db-$stamp.json"
Copy-Item (Join-Path $data 'db.json') $target -Force

# 保留最近 30 份
Get-ChildItem $Dest -Filter 'db-*.json' | Sort-Object LastWriteTime -Descending | Select-Object -Skip 30 |
  Remove-Item -Force -ErrorAction SilentlyContinue

Write-Host "✅ 已备份到：$target" -ForegroundColor Green
if (-not $Quiet) { Read-Host '按回车关闭窗口' }
