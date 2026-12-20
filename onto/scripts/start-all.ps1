<#
.SYNOPSIS
    Onto 本体平台全链启动脚本（T5-1b）。
.DESCRIPTION
    按依赖链启动：
      pmg-mysql 容器就绪（TCP 3306）
        → Fuseki(:3030) → Ontop(:8080) → OntoConnectors(:7311-7314)
        → OntoActions(:7303) → OntoInstances(:7302) → OntoContext(:7301)
    MCP（onto-mcp.jar）不在此链，由宿主按需启动。
    每个环节在进入下一环前等待健康检查通过；任一环节失败立即停止并告警，
    反序回滚本次已启动的服务后退出非零。
    若 6 个 WinSW 服务已安装，通过 WinSW 命令控制（Windows 服务模式）；
    若均未安装（非管理员会话），按 onto/app/<Service>.xml 以控制台子进程运行（同一依赖链与健康门禁）。
.PARAMETER Stop
    逆序停止链上服务（OntoContext → ... → Fuseki）并校验端口释放；不停止 MariaDB 容器。
.PARAMETER TimeoutSec
    单个环节健康检查等待秒数，默认 90。
.PARAMETER ContainerTimeoutSec
    容器就绪等待秒数，默认 120。
.EXAMPLE
    powershell -ExecutionPolicy Bypass -File "D:\My_play\业务本体mcp研究\onto\scripts\start-all.ps1"
    powershell -ExecutionPolicy Bypass -File "D:\My_play\业务本体mcp研究\onto\scripts\start-all.ps1" -Stop
.NOTES
    文件编码：UTF-8 with BOM；路径参数一律双引号。
#>
[CmdletBinding()]
param(
    [switch]$Stop,
    [int]$TimeoutSec = 90,
    [int]$ContainerTimeoutSec = 120
)

$ErrorActionPreference = 'Stop'
$OutputEncoding = [System.Text.Encoding]::UTF8
. (Join-Path $PSScriptRoot 'onto-services.ps1')

$mode = Get-ServiceRunMode
Write-OntoLog 'INFO' "start-all 运行模式=$mode"

if ($Stop) {
    $failed = $false
    $reverse = @($script:ServiceChain)
    [Array]::Reverse($reverse)
    foreach ($svc in $reverse) {
        try {
            Write-OntoLog 'INFO' "停止 $svc ..."
            Stop-OneService -Name $svc -Mode $mode
            Write-OntoLog 'INFO' "$svc 已停止且端口已释放"
        } catch {
            $failed = $true
            Write-OntoLog 'ERROR' "停止 $svc 失败：$($_.Exception.Message)"
        }
    }
    if ($failed) {
        Write-OntoLog 'ERROR' '逆序停止存在失败项（可能有残留进程）'
        exit 1
    }
    Write-OntoLog 'INFO' '全链已按逆序停止，无残留监听端口'
    exit 0
}

$started = @()
try {
    if (-not (Wait-MysqlReady -TimeoutSec $ContainerTimeoutSec)) {
        throw "pmg-mysql 容器未在 ${ContainerTimeoutSec}s 内就绪（需容器 running 且 127.0.0.1:3306 可连）"
    }
    Write-OntoLog 'INFO' 'pmg-mysql 容器就绪（running 且 TCP 3306 可连）'

    foreach ($svc in $script:ServiceChain) {
        if (Test-Health -Name $svc) {
            Write-OntoLog 'INFO' "$svc 已处于健康状态，跳过启动"
            continue
        }
        Write-OntoLog 'INFO' "启动 $svc ..."
        Start-OneService -Name $svc -Mode $mode
        $started += $svc
        if (-not (Wait-Health -Name $svc -TimeoutSec $TimeoutSec)) {
            throw "$svc 健康检查未在 ${TimeoutSec}s 内通过"
        }
        Write-OntoLog 'INFO' "$svc 健康检查通过（ok）"
    }
    $pending = @()
    foreach ($svc in $script:ServiceChain) {
        if (-not (Test-Health -Name $svc)) { $pending += $svc }
    }
    if ($pending.Count -gt 0) {
        throw "启动收尾校验失败，以下服务健康检查未通过：$($pending -join ', ')"
    }
    Write-OntoLog 'INFO' '全链启动完成：容器+Fuseki+Ontop+OntoConnectors+OntoActions+OntoInstances+OntoContext 全部健康；MCP 由宿主按需启动'
    exit 0
} catch {
    Write-OntoLog 'ERROR' "启动失败：$($_.Exception.Message)。开始反序回滚本次已启动服务"
    $rev = @($started)
    [Array]::Reverse($rev)
    foreach ($svc in $rev) {
        try {
            Stop-OneService -Name $svc -Mode $mode
            Write-OntoLog 'WARN' "已回滚停止 $svc"
        } catch {
            Write-OntoLog 'ERROR' "回滚 $svc 失败：$($_.Exception.Message)"
        }
    }
    exit 1
}
