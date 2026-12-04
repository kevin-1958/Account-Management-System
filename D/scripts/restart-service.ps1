# 需要管理员权限：当前不是管理员时，自动以管理员身份重新启动本脚本
$__principal = New-Object Security.Principal.WindowsPrincipal -ArgumentList ([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $__principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
  Write-Host '需要管理员权限，正在请求提权…' -ForegroundColor Yellow
  $__argList = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', ('"' + $PSCommandPath + '"'))
  foreach ($__p in $PSBoundParameters.GetEnumerator()) {
    if ($__p.Value -is [System.Management.Automation.SwitchParameter]) {
      if ($__p.Value.IsPresent) { $__argList += "-$($__p.Key)" }
    } elseif ($__p.Value -is [array]) {
      $__argList += "-$($__p.Key)"
      $__argList += (($__p.Value | ForEach-Object { '"' + $_ + '"' }) -join ',')
    } else {
      $__argList += "-$($__p.Key)"
      $__argList += ('"' + $__p.Value + '"')
    }
  }
  try {
    Start-Process -FilePath 'powershell.exe' -Verb RunAs -ArgumentList $__argList
  } catch {
    Write-Host '提权被取消：请右键本文件 → 以管理员身份运行。' -ForegroundColor Red
    Read-Host '按回车退出'
  }
  exit
}
<#
  重启服务，并做一次健康检查
#>
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$exe = Join-Path $root 'TanboAccountServer.exe'
$svcName = 'TanboAccountServer'

$port = 19180
$cfgPath = Join-Path $root 'config.json'
if (Test-Path $cfgPath) {
  try { $port = [int](Get-Content $cfgPath -Raw -Encoding UTF8 | ConvertFrom-Json).port } catch { }
}

if (-not (Test-Path $exe)) { Write-Host "找不到 $exe" -ForegroundColor Red; Read-Host; exit 1 }

# 先确认服务是否已安装，否则只会在最后看到一句“健康检查未通过”，看不出真正原因
& sc.exe query $svcName *> $null
if ($LASTEXITCODE -ne 0) {
  Write-Host '⚠ 服务还没有安装，无法重启。' -ForegroundColor Yellow
  Write-Host '   请先双击（会弹 UAC，点“是”）：安装为服务.bat'
  Write-Host '   只想临时试用：双击 调试运行.bat（关掉窗口即停止）'
  Read-Host '按回车关闭窗口'
  exit 1
}

Write-Host '==> 重启服务' -ForegroundColor Cyan
Start-Process -FilePath $exe -ArgumentList '-restart' -Wait -WindowStyle Hidden
Start-Sleep -Seconds 1

for ($i = 0; $i -lt 30; $i++) {
  Start-Sleep -Milliseconds 500
  try {
    $h = Invoke-RestMethod "http://127.0.0.1:$port/api/health" -TimeoutSec 2
    if ($h.data.app -eq 'tanbo-account') {
      Write-Host '✅ 服务已重启，运行正常' -ForegroundColor Green
      # 清理被旧进程占用的构建备份（Go 覆盖正在运行的 exe 时会留下 .exe~）
      Get-ChildItem (Join-Path $root '*.exe~') -ErrorAction SilentlyContinue | Remove-Item -Force -ErrorAction SilentlyContinue
      Write-Host ("   版本 {0} · 已运行 {1} 秒" -f $h.data.version, $h.data.uptimeSeconds)
      Read-Host '按回车关闭窗口'
      exit 0
    }
  } catch { }
}
Write-Host '⚠ 重启后健康检查未通过，请查看日志：' -ForegroundColor Yellow
Write-Host "   $root\data\logs\server-$(Get-Date -Format yyyyMMdd).log"
Read-Host '按回车关闭窗口'
