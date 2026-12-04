<#
  构建脚本：生成两个 exe
   - TanboAccountServer.exe  Windows GUI 子系统，双击/服务运行都没有黑窗口（生产用）
   - TanboServerConsole.exe  控制台版本，能看到实时日志（调试用）
  需要本机安装 Go 1.22+（本机已装在 C:\GoSDK\go，脚本会自动寻找）。
#>
param(
  [switch]$SkipConsole
)

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$env:GOFLAGS = '-mod=vendor'
$env:CGO_ENABLED = '0'

$go = 'C:\GoSDK\go\bin\go.exe'
if (-not (Test-Path $go)) {
  $cmd = Get-Command go -ErrorAction SilentlyContinue
  if ($cmd) { $go = $cmd.Source } else { throw '未找到 Go，请安装 Go 1.22+ 或修改本脚本里的 $go 路径' }
}

Push-Location $root
try {
  Write-Host "==> 编译 GUI 版（无黑窗口）" -ForegroundColor Cyan
  & $go build -trimpath -ldflags '-s -w -H windowsgui' -o 'TanboAccountServer.exe' .
  if ($LASTEXITCODE -ne 0) { throw '编译失败' }

  if (-not $SkipConsole) {
    Write-Host "==> 编译控制台调试版" -ForegroundColor Cyan
    & $go build -trimpath -ldflags '-s -w' -o 'TanboServerConsole.exe' .
    if ($LASTEXITCODE -ne 0) { throw '编译失败' }
  }

  Write-Host ''
  Write-Host '构建完成：' -ForegroundColor Green
  Get-ChildItem 'TanboAccountServer.exe', 'TanboServerConsole.exe' -ErrorAction SilentlyContinue |
    ForEach-Object { Write-Host ("  {0}  {1:N1} MB" -f $_.Name, ($_.Length / 1MB)) }
  Write-Host ''
  Write-Host '下一步：右键“以管理员身份”运行 scripts\install-service.ps1 安装为开机自启服务' -ForegroundColor Yellow
}
finally {
  Pop-Location
}
