<#
.SYNOPSIS
    Onto 本体平台服务控制公共函数（T5-1b，供 start-all.ps1 / 后续 stop-all.ps1 / healthcheck.ps1 复用）。
.DESCRIPTION
    服务目录与依赖链以 onto/app/<Service>.xml 为准（6 个 WinSW 定义）；
    - 若 6 个 WinSW 服务均已安装（status != NonExistent）：使用 WinSW 命令 start/stopwait，即 Windows 服务模式；
    - 若均未安装（非管理员开发/演练会话）：按定义 XML 的 executable/arguments/workingdirectory/env 以控制台子进程方式启动，
      PID 记录在 onto/data/logs/run/<Service>.pid，日志重定向到 onto/data/logs/<Service>/console.*.log；
    - 部分安装：视为异常，要求先运行 install-services.ps1（或 -Uninstall）。
    数据库（N2）：远端 MySQL（conf/db.env 的 DB_HOST:DB_PORT）；本模块提供配置读取、
    TCP+认证就绪等待（onto_admin db-ping），不再管理/依赖本地 pmg-mysql 容器。
#>

$script:OntoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$script:AppDir = Join-Path $script:OntoRoot 'app'
$script:LogsDir = Join-Path $script:OntoRoot 'data\logs'
$script:RunDir = Join-Path $script:LogsDir 'run'
$script:DbEnvOverlay = ''
$script:ServiceChain = @('Fuseki', 'Ontop', 'onto_connectors', 'onto_actions', 'onto_instances', 'onto_context')
$script:ServicePorts = @{
    'Fuseki'          = @(3030)
    'Ontop'           = @(8080)
    'onto_connectors'     = @(7311, 7312, 7313, 7314)
    'onto_actions'   = @(7303)
    'onto_instances'  = @(7302)
    'onto_context' = @(7301)
}

function Write-OntoLog {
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
    param([int]$Port, [int]$TimeoutMs = 1000, [string]$Server = '127.0.0.1')
    $client = New-Object System.Net.Sockets.TcpClient
    try {
        $iar = $client.BeginConnect($Server, $Port, $null, $null)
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

function Get-EnvFileValues {
    param([string]$Path)
    $map = @{}
    if (-not $Path -or -not (Test-Path -LiteralPath $Path)) { return $map }
    foreach ($line in (Get-Content -LiteralPath $Path -Encoding UTF8)) {
        $t = $line.Trim()
        if (-not $t -or $t.StartsWith('#') -or -not $t.Contains('=')) { continue }
        $i = $t.IndexOf('=')
        $map[$t.Substring(0, $i).Trim()] = $t.Substring($i + 1).Trim()
    }
    return $map
}

function Set-OntoEnvFile {
    param([string]$Path)
    if (-not $Path) { $script:DbEnvOverlay = ''; return }
    if (-not (Test-Path -LiteralPath $Path)) { throw "数据库覆盖配置文件不存在：`"$Path`"" }
    $script:DbEnvOverlay = (Resolve-Path -LiteralPath $Path).Path
}

function Get-OntoDbConfig {
    # 优先级：进程环境变量 > 覆盖文件（如 conf/db.test.env）> conf/db.env
    $map = @{}
    $base = Join-Path $script:OntoRoot 'conf\db.env'
    foreach ($k in (Get-EnvFileValues $base).Keys) { $map[$k] = (Get-EnvFileValues $base)[$k] }
    if ($script:DbEnvOverlay) {
        $ov = Get-EnvFileValues $script:DbEnvOverlay
        foreach ($k in $ov.Keys) { $map[$k] = $ov[$k] }
    }
    foreach ($k in @('DB_HOST', 'DB_PORT', 'DB_NAME', 'DB_SSL_MODE', 'DB_CONNECT_TIMEOUT', 'DB_SOCKET_TIMEOUT',
                     'ONTO_APP_PASSWORD', 'ONTO_RO_PASSWORD', 'ONTO_GOV_APP_PASSWORD', 'ONTO_AUDIT_APP_PASSWORD')) {
        $v = [Environment]::GetEnvironmentVariable($k, 'Process')
        if ($v) { $map[$k] = $v }
    }
    if (-not $map.ContainsKey('DB_HOST')) { $map['DB_HOST'] = '127.0.0.1' }
    if (-not $map.ContainsKey('DB_PORT')) { $map['DB_PORT'] = '3306' }
    if (-not $map.ContainsKey('DB_NAME')) { $map['DB_NAME'] = 'onto' }
    return $map
}

function Get-JavaExe {
    $javaHome = [Environment]::GetEnvironmentVariable('JAVA_HOME', 'Process')
    if ($javaHome) {
        $cand = Join-Path $javaHome 'bin\java.exe'
        if (Test-Path -LiteralPath $cand) { return $cand }
    }
    $cmd = Get-Command java.exe -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $default = 'C://Program Files\Java\jdk-17\bin\java.exe'
    if (Test-Path -LiteralPath $default) { return $default }
    throw '找不到 java.exe（请设置 JAVA_HOME 或 PATH）'
}

function Get-RootDbCredentials {
    $user = [Environment]::GetEnvironmentVariable('DB_ROOT_USER', 'Process')
    $pwd = [Environment]::GetEnvironmentVariable('DB_ROOT_PASSWORD', 'Process')
    $adminFile = Join-Path $script:OntoRoot 'conf\db.admin.env'
    if ((-not $user -or -not $pwd) -and (Test-Path -LiteralPath $adminFile)) {
        $kv = Get-EnvFileValues $adminFile
        if (-not $user -and $kv.ContainsKey('DB_ROOT_USER')) { $user = $kv['DB_ROOT_USER'] }
        if (-not $pwd -and $kv.ContainsKey('DB_ROOT_PASSWORD')) { $pwd = $kv['DB_ROOT_PASSWORD'] }
    }
    return @{ User = $(if ($user) { $user } else { 'root' }); Password = $pwd }
}

function Test-DbAuth {
    # 经 onto_admin db-ping 做 TLS+认证+SELECT 1 探测（默认 onto_gov_app 账号；不打印口令）
    # 注意：java 的 SLF4J 警告走 stderr，在 ErrorActionPreference=Stop 下会被当成终止性错误；
    # 因此临时改为 Continue 并丢弃 stderr，工作目录固定为 onto 根以便读取 conf/db.env。
    $jar = Join-Path $script:AppDir 'onto_admin.jar'
    if (-not (Test-Path -LiteralPath $jar)) { return $false }
    $java = Get-JavaExe
    $prevOverlay = [Environment]::GetEnvironmentVariable('ONTO_DB_ENV', 'Process')
    $prevEap = $ErrorActionPreference
    $prevLoc = Get-Location
    try {
        $ErrorActionPreference = 'Continue'
        if ($script:DbEnvOverlay) { [Environment]::SetEnvironmentVariable('ONTO_DB_ENV', $script:DbEnvOverlay, 'Process') }
        Set-Location -LiteralPath $script:OntoRoot
        $out = (& $java '-Dfile.encoding=UTF-8' -jar $jar 'db-ping' 2>$null | Out-String)
        $code = $LASTEXITCODE
        return ($code -eq 0 -and $out -match '(?m)^OK ')
    } catch {
        return $false
    } finally {
        Set-Location -LiteralPath $prevLoc
        $ErrorActionPreference = $prevEap
        [Environment]::SetEnvironmentVariable('ONTO_DB_ENV', $prevOverlay, 'Process')
    }
}

function Wait-DbReady {
    param([int]$TimeoutSec = 60)
    $cfg = Get-OntoDbConfig
    $server = [string]$cfg['DB_HOST']
    $port = [int]$cfg['DB_PORT']
    $sw = [Diagnostics.Stopwatch]::StartNew()
    while ($sw.Elapsed.TotalSeconds -lt $TimeoutSec) {
        if ((Test-TcpPort -Port $port -TimeoutMs 1200 -Server $server) -and (Test-DbAuth)) { return $true }
        Start-Sleep -Milliseconds 700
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
            'onto_connectors' {
                foreach ($p in 7311..7314) {
                    $r = Invoke-WebRequest -UseBasicParsing -Uri ("http://127.0.0.1:$p/health") -TimeoutSec 3
                    if ($r.StatusCode -ne 200) { return $false }
                    $j = (Get-ResponseText $r) | ConvertFrom-Json
                    if (-not $j.ok) { return $false }
                }
                return $true
            }
            'onto_actions' {
                $r = Invoke-WebRequest -UseBasicParsing -Uri 'http://127.0.0.1:7303/health' -TimeoutSec 4
                if ($r.StatusCode -ne 200) { return $false }
                $j = (Get-ResponseText $r) | ConvertFrom-Json
                return [bool]$j.ok
            }
            'onto_instances' {
                $r = Invoke-WebRequest -UseBasicParsing -Uri 'http://127.0.0.1:7302/health' -TimeoutSec 4
                if ($r.StatusCode -ne 200) { return $false }
                $j = (Get-ResponseText $r) | ConvertFrom-Json
                return [bool]$j.ok
            }
            'onto_context' {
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
    if ($script:DbEnvOverlay) {
        $saved['ONTO_DB_ENV'] = [Environment]::GetEnvironmentVariable('ONTO_DB_ENV', 'Process')
        [Environment]::SetEnvironmentVariable('ONTO_DB_ENV', $script:DbEnvOverlay, 'Process')
    }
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
            Write-OntoLog 'INFO' "$Name 服务已 Started"
            return
        }
        $out = (& $exe start 2>&1 | Out-String).Trim()
        if ($LASTEXITCODE -ne 0) { throw "WinSW 启动 $Name 失败（exit=$LASTEXITCODE）：$out" }
        return
    }
    $existing = Get-ConsolePid -Name $Name
    if ($existing) {
        Write-OntoLog 'INFO' "$Name 控制台进程已存在（PID=$existing）"
        return
    }
    Start-ConsoleService -Name $Name
    $pidNow = Get-ConsolePid -Name $Name
    Write-OntoLog 'INFO' "$Name 已启动（控制台子进程 PID=$pidNow，日志 $($script:LogsDir)\$Name\console.*.log）"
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
