<#
.SYNOPSIS
    PMG 本体平台服务控制公共函数（T5-1b，供 start-all.ps1 / 后续 stop-all.ps1 / healthcheck.ps1 复用）。
.DESCRIPTION
    服务目录与依赖链以 onto/app/<Service>.xml 为准（6 个 WinSW 定义）；
    - 若 6 个 WinSW 服务均已安装（status != NonExistent）：使用 WinSW 命令 start/stopwait，即 Windows 服务模式；
    - 若均未安装（非管理员开发/演练会话）：按定义 XML 的 executable/arguments/workingdirectory/env 以控制台子进程方式启动，
      PID 记录在 onto/data/logs/run/<Service>.pid，日志重定向到 onto/data/logs/<Service>/console.*.log；
    - 部分安装：视为异常，要求先运行 install-services.ps1（或 -Uninstall）。
    MariaDB 容器 pmg-mysql 由 Docker 托管，本模块提供就绪等待（running + TCP 3306）。
#>

$script:OntoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$script:AppDir = Join-Path $script:OntoRoot 'app'
$script:LogsDir = Join-Path $script:OntoRoot 'data\logs'
$script:RunDir = Join-Path $script:LogsDir 'run'
$script:ServiceChain = @('Fuseki', 'Ontop', 'ExtServices', 'ActionControl', 'InstancesQuery', 'ContextDiscover')
$script:ServicePorts = @{
    'Fuseki'          = @(3030)
    'Ontop'           = @(8080)
    'ExtServices'     = @(7311, 7312, 7313, 7314)
    'ActionControl'   = @(7303)
    'InstancesQuery'  = @(7302)
    'ContextDiscover' = @(7301)
}

function Write-PmgLog {
    param([string]$Level, [string]$Message)
    if (-not (Test-Path -LiteralPath $script:LogsDir)) {
        New-Item -ItemType Directory -Path $script:LogsDir -Force | Out-Null
    }
    $line = "{0} [{1}] {2}" -f (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'), $Level, $Message
    Add-Content -LiteralPath (Join-Path $script:LogsDir 'start-all.log') -Value $line -Encoding UTF8
    Write-Host $line
}

function Get-ServiceControlStatus {
    param([string]$Name)
    $exe = Join-Path $script:AppDir "$Name.exe"
    if (-not (Test-Path -LiteralPath $exe)) { return 'NonExistent' }
    $out = (& $exe status 2>&1 | Out-String).Trim()
    if ($out -match 'NonExistent') { return 'NonExistent' }
    if ($out -match 'Started') { return 'Started' }
    if ($out -match 'Paused') { return 'Paused' }
    if ($out -match 'Stopped') { return 'Stopped' }
    return $out
}

function Get-ServiceRunMode {
    $installed = 0
    foreach ($n in $script:ServiceChain) {
        if ((Get-ServiceControlStatus -Name $n) -ne 'NonExistent') { $installed++ }
    }
    if ($installed -eq 0) { return 'Console' }
    if ($installed -eq $script:ServiceChain.Count) { return 'WinSW' }
    throw "WinSW 服务安装不完整（$installed/$($script:ServiceChain.Count) 已安装）。请以管理员身份运行 onto\scripts\install-services.ps1 补齐，或运行 install-services.ps1 -Uninstall 清理后重试。"
}

function Expand-BasePath {
    param([string]$Text)
    if ($null -eq $Text) { return $Text }
    return $Text.Replace('%BASE%', $script:AppDir).Replace('%base%', $script:AppDir)
}

function Test-TcpPort {
    param([int]$Port, [int]$TimeoutMs = 1000)
    $client = New-Object System.Net.Sockets.TcpClient
    try {
        $iar = $client.BeginConnect('127.0.0.1', $Port, $null, $null)
        if (-not $iar.AsyncWaitHandle.WaitOne($TimeoutMs)) { return $false }
        $client.EndConnect($iar)
        return $true
    } catch {
        return $false
    } finally {
        $client.Close()
    }
}

function Wait-PortClosed {
    param([int]$Port, [int]$TimeoutSec = 20)
    $sw = [Diagnostics.Stopwatch]::StartNew()
    while ($sw.Elapsed.TotalSeconds -lt $TimeoutSec) {
        if (-not (Test-TcpPort -Port $Port -TimeoutMs 500)) { return $true }
        Start-Sleep -Milliseconds 300
    }
    return $false
}

function Get-ContainerStatus {
    try {
        return (docker inspect -f '{{.State.Status}}' pmg-mysql 2>$null | Out-String).Trim()
    } catch {
        return 'unknown'
    }
}

function Wait-MysqlReady {
    param([int]$TimeoutSec = 120)
    $status = Get-ContainerStatus
    if ($status -ne 'running') {
        Write-PmgLog 'WARN' "pmg-mysql 容器状态=$status，尝试 docker start pmg-mysql"
        docker start pmg-mysql 2>&1 | Out-Null
    }
    $sw = [Diagnostics.Stopwatch]::StartNew()
    while ($sw.Elapsed.TotalSeconds -lt $TimeoutSec) {
        if ((Get-ContainerStatus) -eq 'running' -and (Test-TcpPort -Port 3306 -TimeoutMs 800)) { return $true }
        Start-Sleep -Milliseconds 500
    }
    return $false
}

function Get-ResponseText {
    param($Response)
    if ($Response.Content -is [byte[]]) {
        return [System.Text.Encoding]::UTF8.GetString($Response.Content)
    }
    return [string]$Response.Content
}

function Test-Health {
    param([string]$Name)
    $ProgressPreference = 'SilentlyContinue'
    try {
        switch ($Name) {
            'Fuseki' {
                $r = Invoke-WebRequest -UseBasicParsing -Uri 'http://127.0.0.1:3030/$/ping' -TimeoutSec 3
                $txt = Get-ResponseText $r
                return ($r.StatusCode -eq 200 -and $txt -match '\d{4}-\d{2}-\d{2}T')
            }
            'Ontop' {
                $q = [uri]::EscapeDataString('SELECT (COUNT(*) AS ?c) WHERE { ?s ?p ?o }')
                $r = Invoke-WebRequest -UseBasicParsing -Uri ("http://127.0.0.1:8080/sparql?query=" + $q) -Headers @{ Accept = 'application/sparql-results+json' } -TimeoutSec 6
                $txt = Get-ResponseText $r
                return ($r.StatusCode -eq 200 -and $txt -match '"head"')
            }
            'ExtServices' {
                foreach ($p in 7311..7314) {
                    $r = Invoke-WebRequest -UseBasicParsing -Uri ("http://127.0.0.1:$p/health") -TimeoutSec 3
                    if ($r.StatusCode -ne 200) { return $false }
                    $j = (Get-ResponseText $r) | ConvertFrom-Json
                    if (-not $j.ok) { return $false }
                }
                return $true
            }
            'ActionControl' {
                $r = Invoke-WebRequest -UseBasicParsing -Uri 'http://127.0.0.1:7303/health' -TimeoutSec 4
                if ($r.StatusCode -ne 200) { return $false }
                $j = (Get-ResponseText $r) | ConvertFrom-Json
                return [bool]$j.ok
            }
            'InstancesQuery' {
                $r = Invoke-WebRequest -UseBasicParsing -Uri 'http://127.0.0.1:7302/health' -TimeoutSec 4
                if ($r.StatusCode -ne 200) { return $false }
                $j = (Get-ResponseText $r) | ConvertFrom-Json
                return [bool]$j.ok
            }
            'ContextDiscover' {
                $r = Invoke-WebRequest -UseBasicParsing -Uri 'http://127.0.0.1:7301/health' -TimeoutSec 4
                if ($r.StatusCode -ne 200) { return $false }
                $j = (Get-ResponseText $r) | ConvertFrom-Json
                return [bool]$j.ok
            }
            default { return $false }
        }
    } catch {
        return $false
    }
}

function Wait-Health {
    param([string]$Name, [int]$TimeoutSec = 90)
    $sw = [Diagnostics.Stopwatch]::StartNew()
    while ($sw.Elapsed.TotalSeconds -lt $TimeoutSec) {
        if (Test-Health -Name $Name) { return $true }
        Start-Sleep -Milliseconds 700
    }
    return $false
}

function Get-ConsolePid {
    param([string]$Name)
    $pf = Join-Path $script:RunDir "$Name.pid"
    if (-not (Test-Path -LiteralPath $pf)) { return $null }
    $txt = (Get-Content -LiteralPath $pf -Raw).Trim()
    if (-not ($txt -match '^\d+$')) { return $null }
    $proc = Get-Process -Id ([int]$txt) -ErrorAction SilentlyContinue
    if ($null -eq $proc) {
        Remove-Item -LiteralPath $pf -Force -ErrorAction SilentlyContinue
        return $null
    }
    return [int]$txt
}

function Start-ConsoleService {
    param([string]$Name)
    $xmlPath = Join-Path $script:AppDir "$Name.xml"
    if (-not (Test-Path -LiteralPath $xmlPath)) { throw "缺少服务定义：`"$xmlPath`"" }
    [xml]$cfg = Get-Content -LiteralPath $xmlPath -Encoding UTF8 -Raw
    $svc = $cfg.service
    $exe = Expand-BasePath ([string]$svc.executable)
    $argText = Expand-BasePath ([string]$svc.arguments)
    $workDir = Expand-BasePath ([string]$svc.workingdirectory)
    if (-not (Test-Path -LiteralPath $exe)) { throw "服务定义指向的可执行文件不存在：`"$exe`"" }
    if (-not (Test-Path -LiteralPath $workDir)) { throw "服务定义指向的工作目录不存在：`"$workDir`"" }
    if (-not (Test-Path -LiteralPath $script:RunDir)) { New-Item -ItemType Directory -Path $script:RunDir -Force | Out-Null }
    $logDir = Join-Path $script:LogsDir $Name
    if (-not (Test-Path -LiteralPath $logDir)) { New-Item -ItemType Directory -Path $logDir -Force | Out-Null }
    $outLog = Join-Path $logDir 'console.out.log'
    $errLog = Join-Path $logDir 'console.err.log'

    $saved = @{}
    $envNodes = @($svc.env)
    foreach ($e in $envNodes) {
        if ($null -eq $e -or -not $e.name) { continue }
        $saved[$e.name] = [Environment]::GetEnvironmentVariable($e.name, 'Process')
        [Environment]::SetEnvironmentVariable($e.name, (Expand-BasePath ([string]$e.value)), 'Process')
    }
    try {
        $p = Start-Process -FilePath $exe -ArgumentList $argText -WorkingDirectory $workDir `
            -RedirectStandardOutput $outLog -RedirectStandardError $errLog -WindowStyle Hidden -PassThru
    } finally {
        foreach ($k in @($saved.Keys)) {
            [Environment]::SetEnvironmentVariable($k, $saved[$k], 'Process')
        }
    }
    Set-Content -LiteralPath (Join-Path $script:RunDir "$Name.pid") -Value ([string]$p.Id) -Encoding ASCII
}

function Start-OneService {
    param([string]$Name, [string]$Mode)
    if ($Mode -eq 'WinSW') {
        $exe = Join-Path $script:AppDir "$Name.exe"
        $status = Get-ServiceControlStatus -Name $Name
        if ($status -eq 'Started') {
            Write-PmgLog 'INFO' "$Name 服务已 Started"
            return
        }
        $out = (& $exe start 2>&1 | Out-String).Trim()
        if ($LASTEXITCODE -ne 0) { throw "WinSW 启动 $Name 失败（exit=$LASTEXITCODE）：$out" }
        return
    }
    $existing = Get-ConsolePid -Name $Name
    if ($existing) {
        Write-PmgLog 'INFO' "$Name 控制台进程已存在（PID=$existing）"
        return
    }
    Start-ConsoleService -Name $Name
    $pidNow = Get-ConsolePid -Name $Name
    Write-PmgLog 'INFO' "$Name 已启动（控制台子进程 PID=$pidNow，日志 $($script:LogsDir)\$Name\console.*.log）"
}

function Stop-OneService {
    param([string]$Name, [string]$Mode)
    if ($Mode -eq 'WinSW') {
        $exe = Join-Path $script:AppDir "$Name.exe"
        $status = Get-ServiceControlStatus -Name $Name
        if ($status -eq 'Started' -or $status -eq 'Paused') {
            $out = (& $exe stopwait 2>&1 | Out-String).Trim()
            if ($LASTEXITCODE -ne 0) { throw "WinSW 停止 $Name 失败（exit=$LASTEXITCODE）：$out" }
        }
    } else {
        $procId = Get-ConsolePid -Name $Name
        if ($procId) {
            Stop-Process -Id $procId -Force -ErrorAction SilentlyContinue
            $sw = [Diagnostics.Stopwatch]::StartNew()
            while ($sw.Elapsed.TotalSeconds -lt 15) {
                if ($null -eq (Get-Process -Id $procId -ErrorAction SilentlyContinue)) { break }
                Start-Sleep -Milliseconds 300
            }
        }
        $pf = Join-Path $script:RunDir "$Name.pid"
        if (Test-Path -LiteralPath $pf) { Remove-Item -LiteralPath $pf -Force }
    }
    foreach ($port in $script:ServicePorts[$Name]) {
        if (-not (Wait-PortClosed -Port $port -TimeoutSec 20)) {
            throw "$Name 停止后端口 $port 仍被占用（存在残留进程）"
        }
    }
}
