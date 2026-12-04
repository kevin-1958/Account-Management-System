<#
  查看网卡信息（MAC 地址、IP、网关、DNS），用于在路由器里做「固定 IP 绑定」
#>
$ErrorActionPreference = 'Continue'
Write-Host '===== 物理网卡（已连接） =====' -ForegroundColor Cyan
$adapters = Get-NetAdapter -Physical -ErrorAction SilentlyContinue | Where-Object { $_.Status -eq 'Up' }
foreach ($a in $adapters) {
  Write-Host ("  名称：{0}" -f $a.Name) -ForegroundColor Green
  Write-Host ("    描述：{0}" -f $a.InterfaceDescription)
  Write-Host ("    MAC ：{0}" -f $a.MacAddress)
  Write-Host ("    速率：{0}" -f $a.LinkSpeed)
  $ip = Get-NetIPAddress -InterfaceIndex $a.ifIndex -AddressFamily IPv4 -ErrorAction SilentlyContinue
  foreach ($i in $ip) { Write-Host ("    IPv4：{0}/{1}  前缀来源：{2}" -f $i.IPAddress, $i.PrefixLength, $i.PrefixOrigin) }
  $gw = (Get-NetIPConfiguration -InterfaceIndex $a.ifIndex -ErrorAction SilentlyContinue).IPv4DefaultGateway.NextHop
  if ($gw) { Write-Host ("    网关：{0}" -f ($gw -join ', ')) }
  $dns = (Get-DnsClientServerAddress -InterfaceIndex $a.ifIndex -AddressFamily IPv4 -ErrorAction SilentlyContinue).ServerAddresses
  if ($dns) { Write-Host ("    DNS ：{0}" -f ($dns -join ', ')) }
  Write-Host ''
}

Write-Host '提示：' -ForegroundColor Yellow
Write-Host '  1. 推荐做法：登录路由器 → DHCP 静态地址/地址保留 → 把上面这块网卡的 MAC 绑定到一个固定 IP。'
Write-Host '     这样路由器换了、电脑网卡不变，IP 就一直是同一个。'
Write-Host '  2. 也可以直接给本机设静态 IP：脚本 scripts\set-static-ip.ps1（管理员权限）。'
Write-Host '  3. MAC 地址由网卡硬件决定，一般不需要改；确实要改可在网卡属性 → 高级 → 网络地址中设置（部分驱动支持）。'
Write-Host ''
Read-Host '按回车关闭窗口'
