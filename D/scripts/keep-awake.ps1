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
  让这台电脑长期当服务器用：
   - 插电时永不休眠、不关闭硬盘
   - 关闭休眠文件占用（可选，减小 C 盘占用）
   - 电源计划切到高性能
  笔记本请保持插电；合盖休眠可在「电源选项 → 选择关闭盖子的功能」里设为「不采取任何操作」。
#>
$ErrorActionPreference = 'Continue'

Write-Host '==> 当前电源计划' -ForegroundColor Cyan
powercfg /getactivescheme

Write-Host ''
Write-Host '==> 设置插电时永不休眠' -ForegroundColor Cyan
powercfg /change standby-timeout-ac 0
powercfg /change hibernate-timeout-ac 0
powercfg /change disk-timeout-ac 0
powercfg /change monitor-timeout-ac 15

Write-Host '==> 关闭休眠（释放 hiberfil.sys）' -ForegroundColor Cyan
powercfg /hibernate off

Write-Host '==> 切换到高性能电源计划' -ForegroundColor Cyan
powercfg /setactive SCHEME_MIN

Write-Host ''
powercfg /getactivescheme
Write-Host ''
Write-Host '✅ 已完成：插电时不会自动睡眠，服务可以一直在线' -ForegroundColor Green
Write-Host '提示：Windows 更新后可能自动重启，建议在「设置 → Windows 更新 → 活动时间」里避开使用时段。'
Write-Host ''
Read-Host '按回车关闭窗口'
