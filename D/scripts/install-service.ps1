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
  安装为 Windows 服务：
   - 由系统服务管理器启动，没有黑窗口，也不怕被点叉号关掉
   - 开机自动启动（延迟启动，等网络就绪），崩溃自动重启
   - 自动放行防火墙端口，局域网内其他电脑/手机可直接访问
  用法：右键此文件 → 使用 PowerShell 运行（需要管理员权限）
#>
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot          # D 目录
$exe = Join-Path $root 'TanboAccountServer.exe'
$svcName = 'TanboAccountServer'

if (-not (Test-Path $exe)) {
  Write-Host "找不到 $exe" -ForegroundColor Red
  Write-Host "请先在 D 目录运行 build.ps1，或确认 exe 与脚本目录结构完整。" -ForegroundColor Yellow
  Read-Host '按回车退出'
  exit 1
}

$port = 19180
$port2 = 19181
$discoverPort = 48888
$cfgPath = Join-Path $root 'config.json'
if (Test-Path $cfgPath) {
  try {
    $cfg = Get-Content $cfgPath -Raw -Encoding UTF8 | ConvertFrom-Json
    if ($cfg.port) { $port = [int]$cfg.port }
    if ($cfg.port2) { $port2 = [int]$cfg.port2 }
    if ($cfg.discoverPort) { $discoverPort = [int]$cfg.discoverPort }
  } catch {
    Write-Host "config.json 解析失败，使用默认端口 $port" -ForegroundColor Yellow
  }
}

Write-Host "==> 安装服务 $svcName（端口 $port，备用 $port2）" -ForegroundColor Cyan
$installLog = Join-Path $root 'data\logs\install.log'
Start-Process -FilePath $exe -ArgumentList '-install' -Wait -WindowStyle Hidden
Start-Sleep -Milliseconds 800
# 修复/确保开机自启：自动启动 + 崩溃重启
& sc.exe config $svcName start= auto | Out-Null
& sc.exe failure $svcName reset= 86400 actions= restart/5000/restart/10000/restart/30000 | Out-Null

$query = & sc.exe query $svcName 2>&1
if ($LASTEXITCODE -ne 0) {
  Write-Host '安装失败，详细信息：' -ForegroundColor Red
  if (Test-Path $installLog) { Get-Content $installLog -Tail 20 -Encoding UTF8 }
  Write-Host $query
  Write-Host ''
  Write-Host '可改用备用方案（登录后自动后台运行，无黑窗口）：' -ForegroundColor Yellow
  Write-Host '   powershell -ExecutionPolicy Bypass -File .\scripts\install-autostart-user.ps1'
  Read-Host '按回车退出'
  exit 1
}

Write-Host '==> 放行防火墙端口' -ForegroundColor Cyan
$ruleTcp = "Tanbo Account $port TCP"
$ruleTcp2 = "Tanbo Account $port2 TCP"
$ruleUdp = "Tanbo Account $discoverPort UDP"
foreach ($r in @($ruleTcp, $ruleTcp2, $ruleUdp)) {
  & netsh advfirewall firewall delete rule name="$r" | Out-Null
}
& netsh advfirewall firewall add rule name="$ruleTcp" dir=in action=allow protocol=TCP localport=$port | Out-Null
& netsh advfirewall firewall add rule name="$ruleTcp2" dir=in action=allow protocol=TCP localport=$port2 | Out-Null
& netsh advfirewall firewall add rule name="$ruleUdp" dir=in action=allow protocol=UDP localport=$discoverPort | Out-Null

Write-Host '==> 等待服务就绪' -ForegroundColor Cyan
$ok = $false
for ($i = 0; $i -lt 30; $i++) {
  Start-Sleep -Milliseconds 500
  try {
    foreach ($hp in @($port, $port2)) {
      try {
        $health = Invoke-RestMethod "http://127.0.0.1:$hp/api/health" -TimeoutSec 2
        if ($health.data.app -eq 'tanbo-account') { $ok = $true; $port = $hp; break }
      } catch { }
    }
    if ($ok) { break }
  } catch { }
}

Write-Host ''
if ($ok) {
  Write-Host '✅ 安装成功，服务已在后台运行（没有黑窗口）' -ForegroundColor Green
} else {
  Write-Host '⚠ 服务已安装，但健康检查未通过，请查看：' -ForegroundColor Yellow
  Write-Host "   $root\data\logs\server-$(Get-Date -Format yyyyMMdd).log"
}

Write-Host ''
Write-Host '局域网访问地址：' -ForegroundColor Cyan
$ips = Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue |
  Where-Object { $_.IPAddress -notlike '127.*' -and $_.IPAddress -notlike '169.254.*' } |
  Select-Object -Unique IPAddress
foreach ($ip in $ips) { Write-Host ("   http://{0}:{1}/" -f $ip.IPAddress, $port) }
Write-Host ("   本机： http://127.0.0.1:{0}/" -f $port)
Write-Host ''
Write-Host '服务常用命令（管理员 PowerShell）：' -ForegroundColor Cyan
Write-Host "   sc.exe query $svcName        查看状态"
Write-Host "   sc.exe stop $svcName         停止"
Write-Host "   sc.exe start $svcName        启动"
Write-Host "   scripts\uninstall-service.ps1 卸载"
Write-Host ''
Read-Host '按回车关闭窗口'
