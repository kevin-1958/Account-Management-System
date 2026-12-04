# 团播账号管理系统 · 新版一键安装 / 覆盖数据
# 作用：停旧服务 -> 备份旧数据 -> 安装 1.2.0 MSI -> 用本文件夹内 data 覆盖新安装数据 -> 启动并等待健康检查
# 用法：右键“以管理员身份运行”安装升级.bat，或双击后允许 UAC

$ErrorActionPreference = 'Stop'
$pkg = $PSScriptRoot
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$msi = Join-Path $pkg 'TanboAccountSetup.msi'
$dataSrc = Join-Path $pkg 'data'
$target = 'C:\Program Files (x86)\TanboAccountServer'
$targetData = Join-Path $target 'data'
$svc = 'TanboAccountServer'
$transcript = $null

# ---- 管理员自提权 ----
$principal = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    Write-Host '需要管理员权限，正在请求提权，请在弹窗中点“是”...' -ForegroundColor Yellow
    try {
        $argLine = "-NoProfile -ExecutionPolicy Bypass -File `"$PSCommandPath`""
        Start-Process powershell.exe -Verb RunAs -ArgumentList $argLine | Out-Null
    } catch {
        Write-Host '提权被取消，请右键本脚本选择“以管理员身份运行”。' -ForegroundColor Red
        Read-Host '按回车退出'
    }
    exit
}

try { [Console]::OutputEncoding = [Text.Encoding]::UTF8 } catch { }

function Stop-Log {
    if ($script:transcript) {
        try { Stop-Transcript | Out-Null } catch { }
        $script:transcript = $null
    }
}

function Fail($message) {
    Write-Host ''
    Write-Host "❌ $message" -ForegroundColor Red
    Write-Host "日志：$pkg\install-$stamp.log" -ForegroundColor Yellow
    Stop-Log
    Read-Host '按回车退出'
    exit 1
}

function Run($exe, $arguments) {
    & $exe @arguments | Out-Host
}

Write-Host '============================================' -ForegroundColor Cyan
Write-Host ' 团播账号管理系统 · 新版安装 / 数据覆盖' -ForegroundColor Cyan
Write-Host '============================================' -ForegroundColor Cyan
Write-Host "安装包目录：$pkg"
Write-Host "数据快照：$dataSrc"
Write-Host ''

if (-not (Test-Path $msi)) { Fail "找不到安装包：$msi" }
if (-not (Test-Path (Join-Path $dataSrc 'db.json'))) { Fail "找不到数据快照：$dataSrc\db.json" }
if (-not (Test-Path (Join-Path $dataSrc 'db.key'))) { Fail "数据快照缺少 db.key，无法解密数据库" }

try { $transcript = Start-Transcript -Path (Join-Path $pkg "install-$stamp.log") -Force -ErrorAction Stop } catch { $transcript = $null }

# ---- 1. 找到旧服务 / 旧数据，先备份 ----
$svcObj = Get-CimInstance Win32_Service -Filter "Name='$svc'" -ErrorAction SilentlyContinue
$oldDir = $null
if ($svcObj -and $svcObj.PathName) {
    $exePath = $svcObj.PathName.Trim()
    if ($exePath.StartsWith('"')) {
        $end = $exePath.IndexOf('"', 1)
        if ($end -gt 0) { $exePath = $exePath.Substring(1, $end - 1) }
    } else {
        $exePath = ($exePath -split ' ')[0]
    }
    if ($exePath) { $oldDir = Split-Path $exePath -Parent }
}
Write-Host "旧服务路径：$(if ($oldDir) { $oldDir } else { '未检测到（可能是全新安装）' })"

$oldBackup = $null
if ($oldDir -and (Test-Path (Join-Path $oldDir 'data\db.json'))) {
    $desktop = [Environment]::GetFolderPath('Desktop')
    $oldBackup = Join-Path $desktop ("Tanbo旧数据备份-" + $stamp)
    Write-Host "==> 备份旧数据到：$oldBackup"
    New-Item -ItemType Directory -Force $oldBackup | Out-Null
    robocopy (Join-Path $oldDir 'data') $oldBackup /E /COPY:DAT /R:2 /W:2 | Out-Null
    if ($LASTEXITCODE -ge 8) { Fail "旧数据备份失败（robocopy 退出码 $LASTEXITCODE）" }
}

# 判断旧版是否是 MSI 安装（是则让 MSI 自己升级，不能手工删服务）
$uninstallKeys = @(
    'HKLM:\Software\Microsoft\Windows\CurrentVersion\Uninstall\*',
    'HKLM:\Software\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall\*'
)
$product = $null
foreach ($key in $uninstallKeys) {
    $found = Get-ItemProperty $key -ErrorAction SilentlyContinue |
        Where-Object { $_.DisplayName -eq '团播账号管理系统' } |
        Select-Object -First 1
    if ($found) { $product = $found; break }
}

if ($svcObj) {
    Write-Host '==> 停止旧服务'
    sc.exe stop $svc | Out-Host
    Start-Sleep -Seconds 3
    if (-not $product) {
        Write-Host '==> 旧服务不是 MSI 安装，先删除旧服务（数据已备份）'
        sc.exe delete $svc | Out-Host
        Start-Sleep -Seconds 3
    }
}

# ---- 2. 安装 MSI ----
Write-Host '==> 安装新版 MSI（约 1-2 分钟，请勿关闭）'
$msiLog = Join-Path $pkg "msi-$stamp.log"
$msiArgs = @('/i', "`"$msi`"", '/qn', '/norestart', '/l*v', "`"$msiLog`"")
$p = Start-Process msiexec.exe -ArgumentList $msiArgs -Wait -PassThru
Write-Host "MSI 退出码：$($p.ExitCode)"
if ($p.ExitCode -ne 0 -and $p.ExitCode -ne 3010) {
    Fail "MSI 安装失败，退出码 $($p.ExitCode)。请查看 $msiLog"
}
Start-Sleep -Seconds 3

if (-not (Test-Path (Join-Path $target ($svc + '.exe')))) {
    Fail "安装后找不到程序：$target\$svc.exe"
}

# ---- 3. 停新服务，覆盖数据快照 ----
Write-Host '==> 停止新服务，准备导入数据'
sc.exe stop $svc | Out-Host
Start-Sleep -Seconds 4

if (Test-Path (Join-Path $targetData 'db.json')) {
    $beforeImport = Join-Path $target ('data-before-import-' + $stamp)
    Write-Host "==> 新安装自带的数据先移到：$beforeImport"
    Move-Item $targetData $beforeImport -Force
}
New-Item -ItemType Directory -Force $targetData | Out-Null
Write-Host "==> 复制数据快照到：$targetData"
robocopy $dataSrc $targetData /E /COPY:DAT /R:2 /W:2 | Out-Host
if ($LASTEXITCODE -ge 8) { Fail "数据复制失败（robocopy 退出码 $LASTEXITCODE）" }

# ---- 4. 启动并等待 ----
Write-Host '==> 启动服务'
sc.exe start $svc | Out-Host
Start-Sleep -Seconds 5

$port = 0
for ($i = 0; $i -lt 25; $i++) {
    foreach ($candidate in 19180, 19181) {
        try {
            $health = Invoke-RestMethod "http://127.0.0.1:$candidate/api/health" -TimeoutSec 2
            if ($health.data.app -eq 'tanbo-account') { $port = $candidate; break }
        } catch { }
    }
    if ($port -gt 0) { break }
    Start-Sleep -Seconds 1
}

Write-Host ''
if ($port -gt 0) {
    Write-Host '✅ 安装完成，服务已启动' -ForegroundColor Green
    Write-Host "   本机访问：http://127.0.0.1:$port/" -ForegroundColor Cyan
    Write-Host "   数据目录：$targetData"
    if ($oldBackup) { Write-Host "   旧数据备份：$oldBackup" -ForegroundColor Yellow }
    Write-Host '   浏览器打开后确认账号数量是否正常。'
} else {
    Write-Host '⚠ MSI 已安装，但健康检查未通过。' -ForegroundColor Yellow
    Write-Host "   服务状态：sc.exe query $svc"
    Write-Host "   服务日志：$targetData\logs\server-*.log"
    Write-Host "   安装日志：$msiLog"
}
Stop-Log
Write-Host ''
Read-Host '按回车退出'
