<#
.SYNOPSIS
    Onto 平台分享包目标机部署准备脚本（一键完成依赖获取、环境适配与编译落盘）。
.DESCRIPTION
    分享包仅含自有资产（源代码、配置模板、SQL、脚本、文档、测试资产），不含第三方发行包、
    编译产物与本地口令。本脚本在解压后的 onto/ 目录内运行，依次完成：
      1) 前置检查：JDK 17、Maven 3.9+、Python 3、PowerShell 5.1+；
      2) 依赖下载与 SHA-256 校验：Fuseki 5.6.0、Ontop CLI 5.1.0、MariaDB Connector/J 3.5.11、WinSW v2.15.0；
      3) 环境适配：TDB2 数据目录、JDK 路径、ASCII junction 别名（ Ontop 中文路径规避 ）；
      4) 编译落盘：mvn clean package（默认 -DskipTests），7 个 jar 以稳定名拷入 onto/app/ 并生成 onto_mcp.jar.sha256；
         仅当显式指定 -RunTestsAfterDbInit 且数据库已初始化完毕时，才执行真库测试；
      5) 配置初始化：从 db.env.example 生成 db.env（首次），按需渲染 vkg.properties.local；
      6) 自检并输出下一步命令（见《操作本体详细设计》§6.4.3）。
    本脚本不连数据库、不改服务、不安装 Windows 服务，可重复执行（幂等）。
.PARAMETER AliasPath
    Ontop 中文路径规避用的 ASCII junction 路径，默认 C:\ontowk。
.PARAMETER JavaHome
    覆盖 JDK 17 安装目录（默认自动探测 JAVA_HOME / PATH / 常见安装路径）。
.PARAMETER MavenExe
    覆盖 mvn 可执行文件路径（默认自动探测 PATH / 常见安装路径）。
.PARAMETER SkipDownload
    跳过依赖下载（已手工放置 runtime/ 与 app/WinSW-x64.exe 时使用）。
.PARAMETER SkipBuild
    跳过 mvn 编译（已手工放置 app/*.jar 时使用）。
.PARAMETER RunTestsAfterDbInit
    编译时执行 mvn test（默认 -DskipTests）。仅适用于数据库已初始化完毕的目标机：
    需先完成 apply_grants.py accounts / tables / verify、分库建表与基线种子导入，
    使 conf/db.env 中 ONTO_APP_PASSWORD 与 PMG_APP_PASSWORD 为非空且与远端 mysql.user 一致。
    本脚本不执行数据库初始化，仅校验口令齐备后去掉 -DskipTests；未初始化时请去掉该开关。
.PARAMETER Force
    允许覆盖已存在但哈希不匹配的依赖缓存。
.EXAMPLE
    powershell -ExecutionPolicy Bypass -File onto\scripts\bootstrap.ps1
    powershell -ExecutionPolicy Bypass -File onto\scripts\bootstrap.ps1 -AliasPath D:\ontowk -JavaHome D:\jdk-17
    powershell -ExecutionPolicy Bypass -File onto\scripts\bootstrap.ps1 -RunTestsAfterDbInit
.NOTES
    文件编码：UTF-8 with BOM；兼容 Windows PowerShell 5.1。
#>
[CmdletBinding()]
param(
    [string]$AliasPath = 'C:\ontowk',
    [string]$JavaHome = '',
    [string]$MavenExe = '',
    [switch]$SkipDownload,
    [switch]$SkipBuild,
    [switch]$RunTestsAfterDbInit,
    [switch]$Force
)

$ErrorActionPreference = 'Stop'
$OutputEncoding = [System.Text.Encoding]::UTF8
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$ProgressPreference = 'SilentlyContinue'

$OntoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$CacheDir = Join-Path $OntoRoot '.cache\deps'
$Modules = @('onto_common', 'onto_context', 'onto_instances', 'onto_actions',
             'onto_connectors', 'onto_mcp', 'onto_admin')
$WinSwServices = @('Fuseki', 'Ontop', 'onto_connectors', 'onto_actions', 'onto_instances', 'onto_context')

$Deps = @(
    @{ Name = 'Fuseki 5.6.0'; Url = 'https://archive.apache.org/dist/jena/binaries/apache-jena-fuseki-5.6.0.tar.gz';
       Sha = '5833260ae40a4f0dadc92f11510ad836f00ef63f61ea25aabe16d02d697e818d';
       File = 'apache-jena-fuseki-5.6.0.tar.gz';
       Dest = 'runtime\fuseki-5.6.0\apache-jena-fuseki-5.6.0.tar.gz' },
    @{ Name = 'Ontop CLI 5.1.0'; Url = 'https://github.com/ontop/ontop/releases/download/ontop-5.1.0/ontop-cli-5.1.0.zip';
       Sha = 'c4452b45925a9466740d72bce1925d2d0f674cad16032d243691a4235d4a89d6';
       File = 'ontop-cli-5.1.0.zip';
       Dest = 'runtime\ontop-5.1.0\ontop-cli-5.1.0.zip' },
    @{ Name = 'MariaDB Connector/J 3.5.11'; Url = 'https://repo1.maven.org/maven2/org/mariadb/jdbc/mariadb-java-client/3.5.11/mariadb-java-client-3.5.11.jar';
       Sha = '42604178b9e57ec08ee0035079961516f086e455d0141f0b22c6eff29fb2fff4';
       File = 'mariadb-java-client-3.5.11.jar';
       Dest = 'runtime\ontop-5.1.0\jdbc\mariadb-java-client-3.5.11.jar' },
    @{ Name = 'WinSW v2.15.0'; Url = 'https://github.com/winsw/winsw/releases/download/v2.15.0/WinSW-x64.exe';
       Sha = '224bc2a25e9a7897cd465fa77e1e042d8fe317e48ab45c6f8ae1f15452f8f99a';
       File = 'WinSW-x64.exe';
       Dest = 'app\WinSW-x64.exe' }
)

function Write-Step([int]$Step, [int]$Total, [string]$Message) {
    Write-Host ''
    Write-Host ("[{0}/{1}] {2}" -f $Step, $Total, $Message) -ForegroundColor Cyan
}

function Test-Sha256([string]$Path, [string]$Expected) {
    if (-not (Test-Path -LiteralPath $Path)) { return $false }
    $h = (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToLowerInvariant()
    return ($h -eq $Expected.ToLowerInvariant())
}

function Get-Jdk17Exe {
    $cands = @()
    if ($JavaHome) { $cands += (Join-Path $JavaHome 'bin\java.exe') }
    if ($env:JAVA_HOME) { $cands += (Join-Path $env:JAVA_HOME 'bin\java.exe') }
    $cmd = Get-Command java.exe -ErrorAction SilentlyContinue
    if ($cmd) { $cands += $cmd.Source }
    $cands += 'C:\Program Files\Java\jdk-17\bin\java.exe'
    $cands += 'C:\Program Files\Eclipse Adoptium\jdk-17-hotspot\bin\java.exe'
    foreach ($c in $cands) {
        if (-not $c -or -not (Test-Path -LiteralPath $c)) { continue }
        $prev = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        try { $out = (& $c -version 2>&1 | Out-String) } catch { continue }
        finally { $ErrorActionPreference = $prev }
        if ($out -match 'version\s+"17\.') { return $c }
    }
    throw '未找到 JDK 17：请安装 JDK 17 并用 -JavaHome 指定目录，或设置 JAVA_HOME。'
}

function Get-MavenExe {
    $cands = @()
    if ($MavenExe) { $cands += $MavenExe }
    $cmd = Get-Command mvn.cmd, mvn -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($cmd) { $cands += $cmd.Source }
    $cands += (Get-ChildItem 'C:\Program Files\apache-maven-*' -Directory -ErrorAction SilentlyContinue |
               ForEach-Object { Join-Path $_.FullName 'bin\mvn.cmd' })
    foreach ($c in $cands) {
        if ($c -and (Test-Path -LiteralPath $c)) { return $c }
    }
    throw '未找到 Maven 3.9+：请安装 Maven 并用 -MavenExe 指定 mvn.cmd 路径。'
}

function Get-PythonExe {
    $cmd = Get-Command python.exe, python, py -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($cmd) { return $cmd.Source }
    throw '未找到 Python 3：请安装 Python 3 并加入 PATH（用于 tar.gz 解包与配置渲染）。'
}

function Get-BomFlag([string]$Path) {
    $b = [System.IO.File]::ReadAllBytes($Path)
    return ($b.Length -ge 3 -and $b[0] -eq 0xEF -and $b[1] -eq 0xBB -and $b[2] -eq 0xBF)
}

function Set-TextKeepBom([string]$Path, [string]$Text, [bool]$Bom) {
    $enc = New-Object System.Text.UTF8Encoding($Bom)
    [System.IO.File]::WriteAllText($Path, $Text, $enc)
}

function Replace-InFile([string]$Path, [string]$Old, [string]$New) {
    $bom = Get-BomFlag $Path
    $text = [System.IO.File]::ReadAllText($Path, [System.Text.Encoding]::UTF8)
    if (-not $text.Contains($Old)) { return $false }
    $text = $text.Replace($Old, $New)
    Set-TextKeepBom -Path $Path -Text $text -Bom $bom
    return $true
}

function Replace-RegexInFile([string]$Path, [string]$Pattern, [string]$New) {
    $bom = Get-BomFlag $Path
    $text = [System.IO.File]::ReadAllText($Path, [System.Text.Encoding]::UTF8)
    if (-not [regex]::IsMatch($text, $Pattern)) { return $false }
    $text = [regex]::Replace($text, $Pattern, $New)
    Set-TextKeepBom -Path $Path -Text $text -Bom $bom
    return $true
}

function Download-Dep($Dep) {
    $dest = Join-Path $OntoRoot $Dep.Dest
    if (Test-Sha256 -Path $dest -Expected $Dep.Sha) {
        Write-Host ("  已就绪: {0} ({1})" -f $Dep.Name, $Dep.Dest)
        return
    }
    if ((Test-Path -LiteralPath $dest) -and -not $Force) {
        throw ("已存在 {0} 但 SHA-256 不匹配；请核对或加 -Force 覆盖。" -f $dest)
    }
    if (-not (Test-Path -LiteralPath $CacheDir)) {
        New-Item -ItemType Directory -Path $CacheDir -Force | Out-Null
    }
    $cache = Join-Path $CacheDir $Dep.File
    if (-not (Test-Sha256 -Path $cache -Expected $Dep.Sha)) {
        Write-Host ("  下载: {0}" -f $Dep.Url)
        $ok = $false
        for ($try = 1; $try -le 2 -and -not $ok; $try++) {
            try {
                Invoke-WebRequest -UseBasicParsing -Uri $Dep.Url -OutFile $cache -TimeoutSec 600
                $ok = Test-Sha256 -Path $cache -Expected $Dep.Sha
                if (-not $ok) { Write-Warning ("  第 {0} 次下载 SHA-256 不符，重试..." -f $try) }
            } catch {
                Write-Warning ("  第 {0} 次下载失败：{1}" -f $try, $_.Exception.Message)
            }
        }
        if (-not $ok) {
            throw ("依赖下载或校验失败：{0}（期望 SHA-256={1}）。请手工下载至 {2} 后重跑。" -f $Dep.Name, $Dep.Sha, $cache)
        }
    }
    $parent = Split-Path -Parent $dest
    if (-not (Test-Path -LiteralPath $parent)) { New-Item -ItemType Directory -Path $parent -Force | Out-Null }
    Copy-Item -LiteralPath $cache -Destination $dest -Force
    Write-Host ("  校验通过: {0}" -f $Dep.Dest)
}

try {
    Write-Host 'Onto 平台分享包 - 目标机部署准备'
    Write-Host ("工程根: {0}" -f $OntoRoot)

    # ---- 1/6 前置检查 ----
    Write-Step 1 6 '前置检查（JDK 17 / Maven / Python）'
    $JavaExe = Get-Jdk17Exe
    $MvnExe = Get-MavenExe
    $PyExe = Get-PythonExe
    $mvnVer = (& $MvnExe -v 2>&1 | Out-String).Trim() -split "`n" | Select-Object -First 1
    Write-Host ("  JDK 17 : {0}" -f $JavaExe)
    Write-Host ("  Maven  : {0} | {1}" -f $MvnExe, $mvnVer)
    Write-Host ("  Python : {0}" -f $PyExe)

    # ---- 2/6 依赖下载与解包 ----
    Write-Step 2 6 '依赖下载与 SHA-256 校验'
    if ($SkipDownload) {
        Write-Host '  已指定 -SkipDownload，跳过下载'
    } else {
        foreach ($d in $Deps) { Download-Dep $d }

        $fusekiArchive = Join-Path $OntoRoot 'runtime\fuseki-5.6.0\apache-jena-fuseki-5.6.0.tar.gz'
        $fusekiHome = Join-Path $OntoRoot 'runtime\fuseki-5.6.0\apache-jena-fuseki-5.6.0'
        if (-not (Test-Path -LiteralPath (Join-Path $fusekiHome 'fuseki-server.jar'))) {
            Write-Host '  解包 Fuseki 5.6.0 ...'
            & $PyExe -c "import tarfile,sys; t=tarfile.open(sys.argv[1],'r:gz'); t.extractall(sys.argv[2]); t.close()" `
                $fusekiArchive (Join-Path $OntoRoot 'runtime\fuseki-5.6.0')
            if ($LASTEXITCODE -ne 0) { throw 'Fuseki tar.gz 解包失败' }
        }
        if (-not (Test-Path -LiteralPath $fusekiHome)) { throw "Fuseki 解包目录缺失：$fusekiHome" }

        $ontopArchive = Join-Path $OntoRoot 'runtime\ontop-5.1.0\ontop-cli-5.1.0.zip'
        $ontopHome = Join-Path $OntoRoot 'runtime\ontop-5.1.0'
        if (-not (Test-Path -LiteralPath (Join-Path $ontopHome 'lib\ontop-endpoint-5.1.0.jar'))) {
            Write-Host '  解包 Ontop CLI 5.1.0 ...'
            Expand-Archive -LiteralPath $ontopArchive -DestinationPath $ontopHome -Force
        }
        $winSw = Join-Path $OntoRoot 'app\WinSW-x64.exe'
        foreach ($svc in $WinSwServices) {
            Copy-Item -LiteralPath $winSw -Destination (Join-Path $OntoRoot "app\$svc.exe") -Force
        }
        Write-Host ('  WinSW 已复制为 {0} 个服务可执行文件' -f $WinSwServices.Count)
    }

    # ---- 3/6 环境适配 ----
    Write-Step 3 6 '环境适配（TDB2 路径 / JDK 路径 / ASCII junction）'
    $Alias = $AliasPath.TrimEnd('\', '/')
    $AliasUri = ($Alias -replace '\\', '/')
    $drive = [regex]::Match($AliasUri, '^([A-Za-z]):').Groups[1].Value.ToLowerInvariant()
    $AliasBash = if ($drive) { '/' + $drive + $AliasUri.Substring(2) } else { $AliasUri }

    $dataDir = (Join-Path $OntoRoot 'data\fuseki-data\onto_def') -replace '\\', '/'
    $defTtl = Join-Path $OntoRoot 'conf\onto_def.ttl'
    if (-not (Replace-InFile -Path $defTtl -Old '${ONTO_DATA_DIR}' -New $dataDir)) {
        if (-not ([System.IO.File]::ReadAllText($defTtl, [System.Text.Encoding]::UTF8)).Contains('tdb2:location')) {
            throw "conf/onto_def.ttl 缺少 tdb2:location 定义"
        }
    }
    Write-Host ("  TDB2: {0}" -f $dataDir)

    foreach ($svc in $WinSwServices) {
        $xml = Join-Path $OntoRoot "app\$svc.xml"
        $null = Replace-RegexInFile -Path $xml -Pattern '<executable>[^<]*</executable>' -New ("<executable>{0}</executable>" -f $JavaExe)
    }
    $ontopXml = Join-Path $OntoRoot 'app\Ontop.xml'
    $null = Replace-InFile -Path $ontopXml -Old 'file:///C:/ontowk/' -New ("file:///{0}/" -f $AliasUri)
    $null = Replace-InFile -Path $ontopXml -Old 'C:/ontowk' -New $AliasUri
    $startOntop = Join-Path $OntoRoot 'scripts\start-ontop.sh'
    $null = Replace-InFile -Path $startOntop -Old 'ALIAS="/c/ontowk"' -New ("ALIAS=`"{0}`"" -f $AliasBash)
    $null = Replace-InFile -Path $startOntop -Old 'file:///C:/ontowk/' -New ("file:///{0}/" -f $AliasUri)
    $null = Replace-InFile -Path $startOntop -Old 'C:\ontowk' -New $Alias
    $installSvc = Join-Path $OntoRoot 'scripts\install-services.ps1'
    $null = Replace-InFile -Path $installSvc -Old "`$Alias = 'C:\ontowk'" -New ("`$Alias = '{0}'" -f $Alias)
    $null = Replace-InFile -Path $installSvc -Old 'New-Item -ItemType Junction -Path C:\ontowk' -New ("New-Item -ItemType Junction -Path '{0}'" -f $Alias)
    $reload = Join-Path $OntoRoot 'scripts\reload.ps1'
    $null = Replace-RegexInFile -Path $reload -Pattern '\$java = ''[^'']+''' -New ("`$java = '{0}'" -f $JavaExe)
    $grants = Join-Path $OntoRoot 'scripts\apply_grants.py'
    $null = Replace-RegexInFile -Path $grants -Pattern 'default = r"[^"]+"' -New ("default = r`"{0}`"" -f $JavaExe)
    Write-Host ("  JDK : {0}（6 份 WinSW XML + reload.ps1 + apply_grants.py）" -f $JavaExe)
    Write-Host ("  Alias: {0}（Bash={1}）" -f $Alias, $AliasBash)

    if (-not (Test-Path -LiteralPath (Join-Path $Alias 'conf'))) {
        try {
            New-Item -ItemType Junction -Path $Alias -Target $OntoRoot | Out-Null
            Write-Host ("  已创建 junction: {0} -> {1}" -f $Alias, $OntoRoot)
        } catch {
            throw ("创建 junction 失败：{0}。请手工执行：New-Item -ItemType Junction -Path '{1}' -Target '{2}'" -f $_.Exception.Message, $Alias, $OntoRoot)
        }
    } else {
        Write-Host ("  junction 已存在: {0}" -f $Alias)
    }

    # ---- 4/6 编译落盘 ----
    Write-Step 4 6 '编译并落盘 7 个 jar'
    if ($SkipBuild) {
        Write-Host '  已指定 -SkipBuild，跳过编译'
    } else {
        if ($RunTestsAfterDbInit) {
            $dbEnvCheck = Join-Path $OntoRoot 'conf\db.env'
            $envValues = @{}
            if (Test-Path -LiteralPath $dbEnvCheck) {
                foreach ($line in [System.IO.File]::ReadAllLines($dbEnvCheck, [System.Text.Encoding]::UTF8)) {
                    $t = $line.Trim()
                    if ($t -and -not $t.StartsWith('#') -and $t.Contains('=')) {
                        $i = $t.IndexOf('=')
                        $envValues[$t.Substring(0, $i).Trim()] = $t.Substring($i + 1).Trim()
                    }
                }
            }
            foreach ($k in @('ONTO_APP_PASSWORD', 'PMG_APP_PASSWORD')) {
                if (-not $envValues.ContainsKey($k) -or [string]::IsNullOrWhiteSpace($envValues[$k])) {
                    throw ("-RunTestsAfterDbInit 要求数据库已初始化：conf/db.env 缺少非空 $k。" +
                           "请先执行 python scripts\apply_grants.py accounts，完成分库建表与基线种子导入后重跑；" +
                           "仅部署运行时请去掉该开关（默认 -DskipTests）。")
                }
            }
            Write-Host '  已确认 conf/db.env 双账号口令齐备，执行 mvn test（含真库集成测试）'
        }
        $mvnArgs = @('-B', '-f', (Join-Path $OntoRoot 'platform\pom.xml'), 'clean', 'package')
        if (-not $RunTestsAfterDbInit) { $mvnArgs += '-DskipTests' }
        $prev = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        try {
            & $MvnExe @mvnArgs 2>&1 | Out-Host
            $code = $LASTEXITCODE
        } finally { $ErrorActionPreference = $prev }
        if ($code -ne 0) { throw "mvn package 失败（exit=$code）" }
        foreach ($m in $Modules) {
            $src = Join-Path $OntoRoot "platform\$m\target\$m-1.0.0.jar"
            if (-not (Test-Path -LiteralPath $src)) { throw "缺少编译产物：$src" }
            Copy-Item -LiteralPath $src -Destination (Join-Path $OntoRoot "app\$m.jar") -Force
        }
        $sha = (Get-FileHash -LiteralPath (Join-Path $OntoRoot 'app\onto_mcp.jar') -Algorithm SHA256).Hash.ToLowerInvariant()
        [System.IO.File]::WriteAllText((Join-Path $OntoRoot 'app\onto_mcp.jar.sha256'), $sha,
            (New-Object System.Text.UTF8Encoding($false)))
        Write-Host ('  已落盘 {0} 个 jar，onto_mcp.jar.sha256={1}' -f $Modules.Count, $sha)
    }

    # ---- 5/6 配置初始化 ----
    Write-Step 5 6 '配置初始化（不覆盖已有口令文件）'
    $dbEnv = Join-Path $OntoRoot 'conf\db.env'
    if (-not (Test-Path -LiteralPath $dbEnv)) {
        Copy-Item -LiteralPath (Join-Path $OntoRoot 'conf\db.env.example') -Destination $dbEnv
        Write-Host '  已从 db.env.example 创建 conf/db.env：请填写实际 DB_HOST / DB_PORT / DB_NAME / DB_NAME_BIZ 与 root 口令'
    } else {
        Write-Host '  conf/db.env 已存在，保持原样'
    }
    $envText = [System.IO.File]::ReadAllText($dbEnv, [System.Text.Encoding]::UTF8)
    if ($envText -match '(?m)^PMG_APP_PASSWORD=.+') {
        & $PyExe (Join-Path $OntoRoot 'scripts\render_vkg_properties.py')
        if ($LASTEXITCODE -ne 0) { throw 'vkg.properties.local 渲染失败' }
    } else {
        Write-Host '  跳过 vkg.properties.local 渲染：待 apply_grants.py accounts 生成 PMG_APP_PASSWORD 后执行 render_vkg_properties.py'
    }

    # ---- 6/6 自检与下一步 ----
    Write-Step 6 6 '自检与下一步'
    $missing = @()
    foreach ($m in $Modules) {
        if (-not (Test-Path -LiteralPath (Join-Path $OntoRoot "app\$m.jar"))) { $missing += "app\$m.jar" }
    }
    foreach ($svc in $WinSwServices) {
        if (-not (Test-Path -LiteralPath (Join-Path $OntoRoot "app\$svc.exe"))) { $missing += "app\$svc.exe" }
    }
    if (-not (Test-Path -LiteralPath (Join-Path $OntoRoot 'runtime\fuseki-5.6.0\apache-jena-fuseki-5.6.0\fuseki-server.jar'))) {
        $missing += 'runtime/fuseki-5.6.0'
    }
    if (-not (Test-Path -LiteralPath (Join-Path $OntoRoot 'runtime\ontop-5.1.0\lib\ontop-endpoint-5.1.0.jar'))) {
        $missing += 'runtime/ontop-5.1.0'
    }
    if (([System.IO.File]::ReadAllText($defTtl, [System.Text.Encoding]::UTF8)).Contains('${ONTO_DATA_DIR}')) {
        $missing += 'conf/onto_def.ttl 占位符未渲染'
    }
    if ($missing.Count -gt 0) { throw ("自检失败，缺失：{0}" -f ($missing -join ', ')) }
    Write-Host '  自检通过：7 jar + 6 exe + Fuseki/Ontop 依赖 + 配置模板均已就绪。'
    Write-Host ''
    Write-Host '后续部署步骤（详见《操作本体详细设计》§6.4.2-6.4.3）：' -ForegroundColor Green
    Write-Host '  1) 填写 conf/db.env（DB_HOST/DB_PORT/DB_NAME/DB_NAME_BIZ）与 conf/db.admin.env（DB_ROOT_PASSWORD）'
    Write-Host '  2) python scripts\apply_grants.py accounts ; tables ; verify'
    Write-Host '  3) 按 §6.4.3 步骤 3 执行 db-run 建表与触发器'
    Write-Host '  4) python scripts\render_vkg_properties.py'
    Write-Host '  5) 管理员执行 powershell -ExecutionPolicy Bypass -File scripts\install-services.ps1（非管理员可跳过）'
    Write-Host '  6) powershell -ExecutionPolicy Bypass -File scripts\start-all.ps1'
    Write-Host '  7) java -jar app\onto_admin.jar load --file conf\pmg-ontology-v4.ttl --dataset onto_def'
    Write-Host '  8) powershell -ExecutionPolicy Bypass -File scripts\healthcheck.ps1'
    Write-Host ''
} catch {
    Write-Host ''
    Write-Host ("BOOTSTRAP FAILED: {0}" -f $_.Exception.Message) -ForegroundColor Red
    exit 1
}
