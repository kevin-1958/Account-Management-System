<#
  查看服务状态、访问地址与最近日志（普通权限即可运行）
#>
$ErrorActionPreference = 'Continue'
$root = Split-Path -Parent $PSScriptRoot
$svcName = 'TanboAccountServer'
$port = 19180
$cfgPath = Join-Path $root 'config.json'
if (Test-Path $cfgPath) {
  try { $port = [int](Get-Content $cfgPath -Raw -Encoding UTF8 | ConvertFrom-Json).port } catch { }
}

Write-Host '===== 服务状态 =====' -ForegroundColor Cyan
& sc.exe query $svcName

Write-Host ''
Write-Host '===== 健康检查 =====' -ForegroundColor Cyan
try {
  $h = Invoke-RestMethod "http://127.0.0.1:$port/api/health" -TimeoutSec 3
  Write-Host ("应用：{0}  版本：{1}" -f $h.data.app, $h.data.version) -ForegroundColor Green
  Write-Host ("主机：{0}  运行：{1} 秒  时间：{2}" -f $h.data.name, $h.data.uptimeSeconds, $h.data.time)
} catch {
  Write-Host '⚠ 无法访问服务，可能未启动或端口被占用' -ForegroundColor Yellow
  Write-Host "   $($_.Exception.Message)"
}

Write-Host ''
Write-Host '===== 访问地址 =====' -ForegroundColor Cyan
$ips = Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue |
  Where-Object { $_.IPAddress -notlike '127.*' -and $_.IPAddress -notlike '169.254.*' } |
  Select-Object -Unique IPAddress
Write-Host ("   本机：http://127.0.0.1:{0}/" -f $port)
foreach ($ip in $ips) { Write-Host ("   局域网：http://{0}:{1}/" -f $ip.IPAddress, $port) }

Write-Host ''
Write-Host '===== 数据与日志 =====' -ForegroundColor Cyan
$dataDir = Join-Path $root 'data'
if (Test-Path $dataDir) {
  $size = (Get-ChildItem $dataDir -Recurse -File -ErrorAction SilentlyContinue | Measure-Object Length -Sum).Sum
  Write-Host ("   数据目录：{0}（{1:N1} MB）" -f $dataDir, ($size / 1MB))
  $backups = Get-ChildItem (Join-Path $dataDir 'backups') -File -ErrorAction SilentlyContinue
  Write-Host ("   自动备份：{0} 份" -f @($backups).Count)
}
$logFile = Join-Path $dataDir ("logs\server-{0}.log" -f (Get-Date -Format 'yyyyMMdd'))
if (Test-Path $logFile) {
  Write-Host ''
  Write-Host '===== 最近日志 =====' -ForegroundColor Cyan
  Get-Content $logFile -Tail 20 -Encoding UTF8
} else {
  Write-Host '   今天还没有日志文件'
}
Write-Host ''
Read-Host '按回车关闭窗口'
