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
  卸载 Windows 服务并清理防火墙规则（数据文件不会删除）
#>
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$exe = Join-Path $root 'TanboAccountServer.exe'
$svcName = 'TanboAccountServer'

Write-Host '==> 停止并删除服务' -ForegroundColor Cyan
if (Test-Path $exe) {
  Start-Process -FilePath $exe -ArgumentList '-uninstall' -Wait -WindowStyle Hidden
} else {
  & sc.exe stop $svcName | Out-Null
  & sc.exe delete $svcName | Out-Null
}
Start-Sleep -Milliseconds 800

$query = & sc.exe query $svcName 2>&1
if ($LASTEXITCODE -eq 0) {
  Write-Host '⚠ 服务仍然存在，可能被系统占用，请稍后重试或重启电脑后再删除。' -ForegroundColor Yellow
  $log = Join-Path $root 'data\logs\install.log'
  if (Test-Path $log) { Get-Content $log -Encoding UTF8 }
} else {
  Write-Host '✅ 服务已删除' -ForegroundColor Green
}

Write-Host '==> 清理防火墙规则' -ForegroundColor Cyan
foreach ($r in @('Tanbo Account 19180 TCP', 'Tanbo Account 48888 UDP')) {
  & netsh advfirewall firewall delete rule name="$r" | Out-Null
}

Write-Host ''
Write-Host '数据目录保留在：' -ForegroundColor Cyan
Write-Host "   $root\data（如需彻底清除，手动删除该目录即可）"
Write-Host ''
Read-Host '按回车关闭窗口'
