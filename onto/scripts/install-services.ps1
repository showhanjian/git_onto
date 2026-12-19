<#
.SYNOPSIS
    PMG 本体平台 WinSW 服务安装/卸载脚本（T5-1a）
.DESCRIPTION
    基于 onto/app/<Service>.xml 定义安装 6 个常驻 WinSW 服务：
      Fuseki -> Ontop -> ExtServices -> ActionControl -> InstancesQuery -> ContextDiscover
    MariaDB 容器 pmg-mysql 由 Docker 重启策略（unless-stopped）托管，不注册为 WinSW 服务；
    MCP（mcp-server.jar）为宿主按需 stdio 启动，不注册为服务。
    需要以管理员身份运行（WinSW install / uninstall 需要服务管理器权限）。
.PARAMETER Uninstall
    反序卸载 6 个服务（ContextDiscover -> ... -> Fuseki），卸载前先停止。
.EXAMPLE
    powershell -ExecutionPolicy Bypass -File "D:\My_play\业务本体mcp研究\onto\scripts\install-services.ps1"
    powershell -ExecutionPolicy Bypass -File "D:\My_play\业务本体mcp研究\onto\scripts\install-services.ps1" -Uninstall
.NOTES
    文件编码：UTF-8 with BOM；路径参数一律双引号。WinSW 版本 v2.15.0（版本与命名清单 V10）。
#>
[CmdletBinding()]
param(
    [switch]$Uninstall
)

$ErrorActionPreference = 'Stop'
$OutputEncoding = [System.Text.Encoding]::UTF8

$OntoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$AppDir = Join-Path $OntoRoot 'app'
$WinSw = Join-Path $AppDir 'WinSW-x64.exe'
$Services = @('Fuseki', 'Ontop', 'ExtServices', 'ActionControl', 'InstancesQuery', 'ContextDiscover')

function Test-Administrator {
    $identity = [Security.Principal.WindowsIdentity]::GetCurrent()
    $principal = New-Object Security.Principal.WindowsPrincipal($identity)
    return $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
}

if (-not (Test-Administrator)) {
    Write-Error "需要管理员权限：请在“以管理员身份运行”的 PowerShell 中执行本脚本（WinSW 注册/卸载 Windows 服务）。"
    exit 2
}

if (-not (Test-Path -LiteralPath $WinSw)) {
    Write-Error "缺少 WinSW 可执行文件：`"$WinSw`"（v2.15.0，SHA-256 224bc2a25e9a7897cd465fa77e1e042d8fe317e48ab45c6f8ae1f15452f8f99a）。"
    exit 1
}

# Ontop 中文路径规避：ASCII junction C:\ontowk -> onto 根（定义中 file:///C:/ontowk/... 依赖）
$Alias = 'C:\ontowk'
if (-not (Test-Path -LiteralPath (Join-Path $Alias 'conf'))) {
    try {
        New-Item -ItemType Junction -Path $Alias -Target $OntoRoot | Out-Null
        Write-Host "已创建 ASCII junction：$Alias -> $OntoRoot"
    } catch {
        Write-Error "缺少 ASCII junction $Alias 且创建失败：$($_.Exception.Message)。请手工执行：New-Item -ItemType Junction -Path C:\ontowk -Target `"$OntoRoot`""
        exit 1
    }
}

if ($Uninstall) {
    $reverse = $Services.Clone()
    [Array]::Reverse($reverse)
    foreach ($name in $reverse) {
        $exe = Join-Path $AppDir "$name.exe"
        $xml = Join-Path $AppDir "$name.xml"
        if (-not (Test-Path -LiteralPath $exe)) { Write-Host "跳过 $name（缺少 `"$exe`"）"; continue }
        $status = (& $exe status 2>&1 | Out-String).Trim()
        if ($status -eq 'NonExistent') { Write-Host "跳过 $name（未安装）"; continue }
        if ($status -eq 'Started') { & $exe stopwait 2>&1 | Out-Null }
        & $exe uninstall 2>&1 | Out-Null
        $after = (& $exe status 2>&1 | Out-String).Trim()
        Write-Host ("卸载 {0}: status={1}" -f $name, $after)
        if ($after -ne 'NonExistent') {
            Write-Error "卸载 $name 失败（status=$after）"
            exit 1
        }
    }
    Write-Host 'WinSW 服务卸载完成（6 个）。'
    exit 0
}

# 安装前检查：6 份定义与 jar
foreach ($name in $Services) {
    $xml = Join-Path $AppDir "$name.xml"
    if (-not (Test-Path -LiteralPath $xml)) { Write-Error "缺少服务定义：`"$xml`""; exit 1 }
}
foreach ($jar in @('context-discover.jar', 'instances-query.jar', 'action-control.jar', 'ext-services.jar')) {
    $p = Join-Path $AppDir $jar
    if (-not (Test-Path -LiteralPath $p)) { Write-Error "缺少运行 jar：`"$p`"（先执行 mvn package 并拷入 onto/app/）"; exit 1 }
}

# 确保 MariaDB 容器重启策略（仅 update，不重建容器、不写入口令）
try {
    $policy = (docker inspect -f '{{.HostConfig.RestartPolicy.Name}}' pmg-mysql 2>$null | Out-String).Trim()
    if ($policy -ne 'unless-stopped') {
        docker update --restart unless-stopped pmg-mysql | Out-Null
        Write-Host 'pmg-mysql 重启策略已设为 unless-stopped'
    }
} catch {
    Write-Warning "未能设置 pmg-mysql 重启策略（Docker 不可用？）：$($_.Exception.Message)"
}

$failed = $false
foreach ($name in $Services) {
    $exe = Join-Path $AppDir "$name.exe"
    $xml = Join-Path $AppDir "$name.xml"
    $logDir = Join-Path $OntoRoot ("data\logs\" + $name)
    if (-not (Test-Path -LiteralPath $logDir)) { New-Item -ItemType Directory -Path $logDir -Force | Out-Null }
    if (-not (Test-Path -LiteralPath $exe)) {
        Copy-Item -LiteralPath $WinSw -Destination $exe -Force
    }
    $status = (& $exe status 2>&1 | Out-String).Trim()
    if ($status -ne 'NonExistent') {
        Write-Host ("跳过安装 {0}（已存在，status={1}）" -f $name, $status)
        continue
    }
    & $exe install 2>&1 | Out-Host
    $installed = (& $exe status 2>&1 | Out-String).Trim()
    Write-Host ("安装 {0}: status={1}" -f $name, $installed)
    if ($installed -ne 'Stopped') {
        Write-Error "安装 $name 后状态异常：$installed（定义 `"$xml`"）"
        $failed = $true
        break
    }
}

if ($failed) { exit 1 }

Write-Host '逐服务状态（应为已安装/Stopped 或 Started）：'
foreach ($name in $Services) {
    $exe = Join-Path $AppDir "$name.exe"
    $status = (& $exe status 2>&1 | Out-String).Trim()
    Write-Host ("  {0}: {1}" -f $name, $status)
}
Write-Host '安装完成。下一步：以管理员身份运行 onto\scripts\start-all.ps1 按依赖链启动。'
exit 0
