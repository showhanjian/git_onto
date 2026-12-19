<#
.SYNOPSIS
    PMG 本体平台本体重载脚本（T5-2）。
.DESCRIPTION
    通过 onto/app/admin-cli.jar 的 reload 子命令对 Fuseki 定义库 onto-def 执行
    CLEAR DEFAULT + PUT 重载（默认本体文件 graphdb/import/pmg-ontology-v4.ttl），
    重载后校验三元组数 > 0；若 ContextDiscover(:7301) 正在运行，则重启该服务以刷新标签索引语料
    （LabelIndex 仅在启动/空索引时拉取）。服务未启动时允许仅重载 Fuseki（需 3030 在监听），
    否则提示先运行 start-all.ps1。
.PARAMETER OntologyFile
    可选：指定重载的 TTL 文件；默认 graphdb/import/pmg-ontology-v4.ttl（缺省回退 ontology/pmg-ontology-v4.ttl）。
.PARAMETER SkipContextRestart
    可选：不重启 ContextDiscover（不刷新标签索引）。
.EXAMPLE
    powershell -ExecutionPolicy Bypass -File "D:\My_play\业务本体mcp研究\onto\scripts\reload.ps1"
.NOTES
    文件编码：UTF-8 with BOM；路径参数一律双引号。
#>
[CmdletBinding()]
param(
    [string]$OntologyFile = '',
    [switch]$SkipContextRestart
)

$ErrorActionPreference = 'Stop'
$OutputEncoding = [System.Text.Encoding]::UTF8
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
. (Join-Path $PSScriptRoot 'pmg-services.ps1')

$java = 'C:\Program Files\Java\jdk-17\bin\java.exe'
$jar = Join-Path $script:AppDir 'admin-cli.jar'
if (-not (Test-Path -LiteralPath $jar)) { Write-Error "缺少 admin-cli.jar：`"$jar`"（先构建并拷入 onto/app/）"; exit 1 }

if (-not $OntologyFile) {
    $repoRoot = Split-Path $script:OntoRoot -Parent
    $cand1 = Join-Path $repoRoot 'graphdb\import\pmg-ontology-v4.ttl'
    $cand2 = Join-Path $repoRoot 'ontology\pmg-ontology-v4.ttl'
    if (Test-Path -LiteralPath $cand1) {
        $OntologyFile = $cand1
    } elseif (Test-Path -LiteralPath $cand2) {
        $OntologyFile = $cand2
    } else {
        Write-Error "未找到默认本体文件（`"$cand1`" / `"$cand2`"），请用 -OntologyFile 指定"
        exit 2
    }
}
if (-not (Test-Path -LiteralPath $OntologyFile)) { Write-Error "本体文件不存在：`"$OntologyFile`""; exit 1 }

if (-not (Test-TcpPort -Port 3030 -TimeoutMs 1200)) {
    Write-Error 'Fuseki(:3030) 未监听，无法重载本体；请先运行 start-all.ps1'
    exit 1
}

Write-Host "[reload] 配置模式=$((Get-ServiceRunMode))；本体文件=$OntologyFile"
$javaArgs = @('-Dfile.encoding=UTF-8', '-Dstdout.encoding=UTF-8', '-Dstderr.encoding=UTF-8', '-Duser.timezone=Asia/Shanghai', '-jar', $jar, 'reload', '--file', $OntologyFile, '--dataset', 'onto-def')
$oldEap = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
$lines = & $java @javaArgs 2>&1
$code = $LASTEXITCODE
$ErrorActionPreference = $oldEap
foreach ($l in @($lines)) { Write-Host ([string]$l) }
if ($code -ne 0) {
    Write-Host "[reload] admin-cli reload 失败（exit=$code）"
    exit 1
}
$outText = (@($lines) | Out-String)
if ($outText -notmatch 'triples=(\d+)') {
    Write-Host '[reload] 告警：未在 admin-cli 输出中解析到 triples=<n>，请人工核实'
} else {
    $triples = [int]$Matches[1]
    if ($triples -le 0) { Write-Host "[reload] 失败：重载后三元组数=$triples"; exit 1 }
    Write-Host "[reload] onto-def 重载完成，三元组数=$triples"
}

if (-not $SkipContextRestart) {
    $mode = Get-ServiceRunMode
    $cdRunning = (Test-TcpPort -Port 7301 -TimeoutMs 800)
    if (-not $cdRunning -and $mode -eq 'Console') { $cdRunning = ($null -ne (Get-ConsolePid -Name 'ContextDiscover')) }
    if (-not $cdRunning -and $mode -eq 'WinSW') { $cdRunning = ((Get-ServiceControlStatus -Name 'ContextDiscover') -eq 'Started') }
    if ($cdRunning) {
        Write-Host '[reload] 重启 ContextDiscover 以刷新标签索引语料...'
        Stop-OneService -Name 'ContextDiscover' -Mode $mode
        Start-OneService -Name 'ContextDiscover' -Mode $mode
        if (-not (Wait-Health -Name 'ContextDiscover' -TimeoutSec 60)) {
            Write-Host '[reload] ContextDiscover 重启后健康检查未通过'
            exit 1
        }
        Write-Host '[reload] ContextDiscover 已重启且健康'
    } else {
        Write-Host '[reload] ContextDiscover 未运行，跳过标签索引刷新'
    }
}

Write-Host '[reload] 本体重载完成'
exit 0
