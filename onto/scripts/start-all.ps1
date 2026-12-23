<#
.SYNOPSIS
    Onto 本体平台全链启动脚本（T5-1b / N2）。
.DESCRIPTION
    按依赖链启动（N2：数据库为远端阿里云 MySQL，先做 TCP+TLS+认证探测）：
      远端 DB 就绪（conf/db.env 的 DB_HOST:DB_PORT，TCP + onto_admin db-ping）
        → Fuseki(:3030) → Ontop(:8080) → onto_connectors(:7311-7314)
        → onto_actions(:7303) → onto_instances(:7302) → onto_context(:7301)
    MCP（onto_mcp.jar）不在此链，由宿主按需启动。
    每个环节在进入下一环前等待健康检查通过；任一环节失败立即停止并告警，
    反序回滚本次已启动的服务后退出非零。
    若 6 个 WinSW 服务已安装，通过 WinSW 命令控制（Windows 服务模式；-EnvFile 仅控制台模式生效）；
    若均未安装（非管理员会话），按 onto/app/<Service>.xml 以控制台子进程运行（同一依赖链与健康门禁）。
.PARAMETER Stop
    逆序停止链上服务（onto_context → ... → Fuseki）并校验端口释放；不影响远端数据库。
.PARAMETER TimeoutSec
    单个环节健康检查等待秒数，默认 90。
.PARAMETER DbTimeoutSec
    远端数据库就绪等待秒数，默认 60（兼容旧参数名 -ContainerTimeoutSec）。
.PARAMETER EnvFile
    可选：数据库覆盖配置文件（如 conf\db.test.env，仅覆盖 DB_NAME=onto_test）；
    仅控制台模式生效，供 run-tests.ps1 测试编排使用。
.EXAMPLE
    start-all.ps1
    start-all.ps1 -Stop
.NOTES
    文件编码：UTF-8 with BOM；路径参数一律双引号。
#>
[CmdletBinding()]
param(
    [switch]$Stop,
    [int]$TimeoutSec = 90,
    [Alias('ContainerTimeoutSec')][int]$DbTimeoutSec = 60,
    [string]$EnvFile = ''
)

$ErrorActionPreference = 'Stop'
$OutputEncoding = [System.Text.Encoding]::UTF8
. (Join-Path $PSScriptRoot 'onto_services.ps1')

if ($EnvFile) { Set-OntoEnvFile $EnvFile }
$mode = Get-ServiceRunMode
Write-OntoLog 'INFO' "start-all 运行模式=$mode"
if ($EnvFile) { Write-OntoLog 'INFO' "数据库覆盖配置=$EnvFile（仅控制台模式注入子进程 ONTO_DB_ENV）" }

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
    Write-OntoLog 'INFO' '全链已按逆序停止，无残留监听端口（远端数据库保持运行）'
    exit 0
}

$started = @()
try {
    if (-not (Wait-DbReady -TimeoutSec $DbTimeoutSec)) {
        throw "远端数据库未在 ${DbTimeoutSec}s 内就绪（需 DB_HOST:DB_PORT TCP 可连且 onto_admin db-ping 认证通过；检查 conf/db.env / 白名单 / 口令）"
    }
    $dbCfg = Get-OntoDbConfig
    Write-OntoLog 'INFO' ("远端数据库就绪（{0}:{1}，TLS+认证探测通过，库={2}）" -f $dbCfg['DB_HOST'], $dbCfg['DB_PORT'], $dbCfg['DB_NAME'])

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
    if (-not (Wait-DbReady -TimeoutSec 10)) { $pending += 'DB' }
    foreach ($svc in $script:ServiceChain) {
        if (-not (Test-Health -Name $svc)) { $pending += $svc }
    }
    if ($pending.Count -gt 0) {
        throw "启动收尾校验失败，以下服务健康检查未通过：$($pending -join ', ')"
    }
    Write-OntoLog 'INFO' '全链启动完成：远端DB+Fuseki+Ontop+onto_connectors+onto_actions+onto_instances+onto_context 全部健康；MCP 由宿主按需启动'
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
