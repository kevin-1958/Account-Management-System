<#
  给服务器电脑设置固定 IP（或改回自动获取 DHCP）
  推荐优先在路由器里按 MAC 做 DHCP 地址保留；本脚本用于无法改路由器时。

  示例（管理员 PowerShell）：
    .\set-static-ip.ps1 -IPAddress 192.168.1.50 -Gateway 192.168.1.1 -PrefixLength 24
    .\set-static-ip.ps1 -Dhcp          # 改回自动获取

  注意：IP 设错会导致这台电脑上不了网，请先运行 show-network.ps1 看清当前网关与网段。
#>
param(
  [string]$InterfaceAlias,
  [string]$IPAddress,
  [int]$PrefixLength = 24,
  [string]$Gateway,
  [string[]]$DNS = @('223.5.5.5', '119.29.29.29'),
  [switch]$Dhcp
)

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
$ErrorActionPreference = 'Stop'

# 允许 -DNS 传入多个地址（逗号分隔或数组），统一成数组
$DNS = @($DNS | ForEach-Object { $_ -split ',' } | Where-Object { $_ -and $_.Trim() -ne '' } | ForEach-Object { $_.Trim() })
if ($DNS.Count -eq 0) { $DNS = @('223.5.5.5', '119.29.29.29') }

if (-not $InterfaceAlias) {
  $adapter = Get-NetAdapter -Physical | Where-Object { $_.Status -eq 'Up' } | Select-Object -First 1
  if (-not $adapter) { throw '没有找到已连接的物理网卡，请用 -InterfaceAlias 指定网卡名称（见 show-network.ps1）' }
  $InterfaceAlias = $adapter.Name
}
$adapter = Get-NetAdapter -Name $InterfaceAlias -ErrorAction Stop
$mac = $adapter.MacAddress
Write-Host ("网卡：{0}  MAC：{1}" -f $adapter.Name, $mac) -ForegroundColor Cyan

if ($Dhcp) {
  Write-Host '==> 切换为自动获取 IP（DHCP）' -ForegroundColor Cyan
  & netsh interface ip set address name="$InterfaceAlias" source=dhcp | Out-Null
  & netsh interface ip set dns name="$InterfaceAlias" source=dhcp | Out-Null
  Start-Sleep -Seconds 2
  Get-NetIPAddress -InterfaceAlias $InterfaceAlias -AddressFamily IPv4 -ErrorAction SilentlyContinue |
    ForEach-Object { Write-Host ("   当前 IP：{0}/{1}" -f $_.IPAddress, $_.PrefixLength) }
  Write-Host '✅ 已改回自动获取' -ForegroundColor Green
  Read-Host '按回车关闭窗口'
  exit 0
}

if (-not $IPAddress) { throw '请用 -IPAddress 指定要设置的 IP，例如 -IPAddress 192.168.1.50；或加 -Dhcp 改回自动获取' }
if ($IPAddress -notmatch '^\d{1,3}(\.\d{1,3}){3}$') { throw "IP 格式不正确：$IPAddress" }
if (-not $Gateway) {
  $Gateway = (Get-NetIPConfiguration -InterfaceAlias $InterfaceAlias).IPv4DefaultGateway.NextHop
  if (-not $Gateway) { throw '请用 -Gateway 指定网关，例如 -Gateway 192.168.1.1' }
}

# 网关与 IP 必须在同网段
$ipBytes = $IPAddress.Split('.')
$gwBytes = $Gateway.Split('.')
if ($ipBytes[0] -ne $gwBytes[0] -or $ipBytes[1] -ne $gwBytes[1] -or $ipBytes[2] -ne $gwBytes[2]) {
  Write-Host "⚠ IP $IPAddress 与网关 $Gateway 看起来不在同一网段，请确认！（继续执行 5 秒后开始）" -ForegroundColor Yellow
  Start-Sleep -Seconds 5
}

Write-Host "==> 设置静态 IP：$IPAddress/$PrefixLength  网关：$Gateway  DNS：$($DNS -join ', ')" -ForegroundColor Cyan
Get-NetIPAddress -InterfaceAlias $InterfaceAlias -AddressFamily IPv4 -ErrorAction SilentlyContinue |
  Where-Object { $_.PrefixOrigin -ne 'WellKnown' } |
  Remove-NetIPAddress -Confirm:$false -ErrorAction SilentlyContinue
Remove-NetRoute -InterfaceAlias $InterfaceAlias -DestinationPrefix '0.0.0.0/0' -Confirm:$false -ErrorAction SilentlyContinue
New-NetIPAddress -InterfaceAlias $InterfaceAlias -IPAddress $IPAddress -PrefixLength $PrefixLength -DefaultGateway $Gateway | Out-Null
Set-DnsClientServerAddress -InterfaceAlias $InterfaceAlias -ServerAddresses $DNS
Start-Sleep -Seconds 1

Write-Host ''
Write-Host '当前配置：' -ForegroundColor Cyan
Get-NetIPConfiguration -InterfaceAlias $InterfaceAlias | Format-List InterfaceAlias, IPv4Address, IPv4DefaultGateway, DNSServer | Out-String | Write-Host

$ping = Test-Connection -ComputerName $Gateway -Count 2 -Quiet -ErrorAction SilentlyContinue
if ($ping) {
  Write-Host "✅ 网关 $Gateway 可达，网络正常" -ForegroundColor Green
} else {
  Write-Host "⚠ 网关 $Gateway 不可达，请检查网线/WiFi 与网段设置" -ForegroundColor Yellow
}

Write-Host ''
Write-Host '提示：把本机 IP 纳入浏览器与安卓端的服务器地址，例如：'
Write-Host ("   http://{0}:19180/" -f $IPAddress)
Write-Host ''
Read-Host '按回车关闭窗口'
