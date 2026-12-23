<#
.SYNOPSIS
    Onto 本体平台备份与恢复脚本（T5-2 / N2：远端 MySQL）。
.DESCRIPTION
    备份（默认动作）：
      1) mariadb-dump 远端 onto 库（经一次性 Docker 客户端容器 mariadb:11.8，TLS 连接 DB_HOST:DB_PORT；
         --single-transaction --routines --triggers --events --databases onto）
         → onto/backup/mysql/onto_<yyyyMMdd-HHmmss>.sql
      2) TDB2 目录 onto/data/fuseki-data/onto_def → onto/backup/tdb2/onto_def-<yyyyMMdd-HHmmss>/
         （robocopy 复制，排除运行时锁文件 tdb.lock；恢复后自动重建）
      3) 生成清单 onto/backup/manifest-<ts>.json 与 latest.txt（含字节数、SHA-256）
    恢复（-Restore）：
      要求 6 个服务已停止（端口 3030/8080/7301-7303/7311-7314 全部释放，先运行 stop-all.ps1）；
      -DbDump <sql> 恢复远端库（一次性 Docker 客户端容器导入）；
      -Tdb2Backup <dir> 替换 TDB2 目录并校验 Data-0001 SHA-256；
      -RestoreFrom <manifest.json> 可从备份清单直接取路径。恢复后需 start-all.ps1 并核验。
    口令：数据库 root 口令只从环境变量 DB_ROOT_PASSWORD 或本地不入库文件 onto/conf/db.admin.env 读取
         （不写死、不入库）；连接参数来自 conf/db.env。
    前置：本机 Docker 可用且存在镜像 mariadb:11.8（仅作命令行客户端，不启动本地数据库容器）。
.EXAMPLE
    backup.ps1
    backup.ps1 -Restore -RestoreFrom "D:\My_play\业务本体mcp研究\onto\backup\manifest-<ts>.json"
.NOTES
    文件编码：UTF-8 with BOM；路径参数一律双引号。
#>
[CmdletBinding()]
param(
    [string]$OutRoot = '',
    [string]$DbRootUser = '',
    [switch]$Restore,
    [string]$DbDump = '',
    [string]$Tdb2Backup = '',
    [string]$RestoreFrom = '',
    [string]$MysqlImage = 'mariadb:11.8'
)

$ErrorActionPreference = 'Stop'
$OutputEncoding = [System.Text.Encoding]::UTF8
. (Join-Path $PSScriptRoot 'onto_services.ps1')

if (-not $OutRoot) { $OutRoot = Join-Path $script:OntoRoot 'backup' }
$Tdb2Source = Join-Path $script:OntoRoot 'data\fuseki-data\onto_def'
$dbCfg = Get-OntoDbConfig
$dbHost = [string]$dbCfg['DB_HOST']
$dbPort = [string]$dbCfg['DB_PORT']
$dbName = [string]$dbCfg['DB_NAME']
if ($dbName -notmatch '^[A-Za-z0-9_]+$' -or $dbHost -notmatch '^[A-Za-z0-9_.:-]+$' -or $dbPort -notmatch '^\d+$') {
    Write-Error "conf/db.env 连接参数非法：host=$dbHost port=$dbPort db=$dbName"
    exit 2
}
$cred = Get-RootDbCredentials
$dbPwd = $cred.Password
if (-not $DbRootUser) { $DbRootUser = $cred.User }
if ($DbRootUser -notmatch '^[A-Za-z0-9_]+$') {
    Write-Error "非法数据库账号：$DbRootUser"
    exit 2
}

function Get-FileSha256 {
    param([string]$Path)
    $h = Get-FileHash -Algorithm SHA256 -LiteralPath $Path
    if ($null -eq $h) { throw "计算 SHA-256 失败：`"$Path`"" }
    return $h.Hash.ToLowerInvariant()
}

function Get-DirSha256 {
    param([string]$Dir)
    $files = Get-ChildItem -LiteralPath $Dir -Recurse -File | Sort-Object FullName
    $sb = New-Object System.Text.StringBuilder
    foreach ($f in $files) {
        $rel = $f.FullName.Substring($Dir.Length + 1).Replace('\', '/')
        $h = (Get-FileHash -Algorithm SHA256 -LiteralPath $f.FullName).Hash.ToLowerInvariant()
        [void]$sb.Append($rel).Append('=').Append($h).Append([Environment]::NewLine)
    }
    $sha = [System.Security.Cryptography.SHA256]::Create()
    $bytes = $sha.ComputeHash([System.Text.Encoding]::UTF8.GetBytes($sb.ToString()))
    return (-join ($bytes | ForEach-Object { $_.ToString('x2') }))
}

function Assert-DockerImage {
    if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
        throw '未找到 docker 命令；备份/恢复需要 Docker 仅作客户端容器运行 mariadb:11.8。'
    }
    $prev = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        & docker image inspect $MysqlImage 2>&1 | Out-Null
        $ok = ($LASTEXITCODE -eq 0)
    } finally { $ErrorActionPreference = $prev }
    if (-not $ok) {
        throw "缺少 Docker 镜像 $MysqlImage；请先执行 docker pull $MysqlImage"
    }
}

function Invoke-DbDumpToFile {
    param([string]$DestFile)
    $ErrorActionPreference = 'Continue'
    Assert-DockerImage
    $inner = "mariadb-dump -h $dbHost -P $dbPort -u $DbRootUser --single-transaction --routines --triggers --events --default-character-set=utf8mb4 --databases $dbName --result-file=/tmp/onto_dump.sql"
    $cid = (& docker create -e "MYSQL_PWD=$dbPwd" $MysqlImage sh -c $inner 2>&1 | Out-String).Trim()
    if ($LASTEXITCODE -ne 0 -or $cid -notmatch '^[0-9a-f]{12,}$') {
        throw "docker create 失败：$cid"
    }
    try {
        & docker start -a $cid 2>&1 | Out-Null
        $rc = $LASTEXITCODE
        if ($rc -ne 0) {
            $log = (& docker logs $cid 2>&1 | Out-String).Trim()
            throw "mariadb-dump 失败（exit=$rc）：$log"
        }
        & docker cp "${cid}:/tmp/onto_dump.sql" $DestFile 2>&1 | Out-Null
        if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $DestFile)) {
            throw "dump 文件拷出失败（docker cp exit=$LASTEXITCODE）"
        }
    } finally {
        & docker rm -f $cid 2>&1 | Out-Null
    }
}

function Invoke-DbImportFromFile {
    param([string]$SrcFile)
    $ErrorActionPreference = 'Continue'
    Assert-DockerImage
    $inner = "mariadb -h $dbHost -P $dbPort -u $DbRootUser --default-character-set=utf8mb4 < /tmp/onto_restore.sql"
    $cid = (& docker create -e "MYSQL_PWD=$dbPwd" $MysqlImage sh -c $inner 2>&1 | Out-String).Trim()
    if ($LASTEXITCODE -ne 0 -or $cid -notmatch '^[0-9a-f]{12,}$') {
        throw "docker create 失败：$cid"
    }
    try {
        & docker cp $SrcFile "${cid}:/tmp/onto_restore.sql" 2>&1 | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "docker cp 备份文件入客户端容器失败（exit=$LASTEXITCODE）" }
        & docker start -a $cid 2>&1 | Out-Null
        $rc = $LASTEXITCODE
        if ($rc -ne 0) {
            $log = (& docker logs $cid 2>&1 | Out-String).Trim()
            throw "mariadb 导入失败（exit=$rc）：$log"
        }
    } finally {
        & docker rm -f $cid 2>&1 | Out-Null
    }
}

function Invoke-AdminSql {
    param([string]$Sql, [string]$Database = '')
    $ErrorActionPreference = 'Continue'
    $java = Get-JavaExe
    $jar = Join-Path $script:AppDir 'onto_admin.jar'
    if (-not (Test-Path -LiteralPath $jar)) { throw "缺少 $jar（先 mvn package 并拷入 onto/app/）" }
    $savedUser = [Environment]::GetEnvironmentVariable('DB_ROOT_USER', 'Process')
    $savedPwd = [Environment]::GetEnvironmentVariable('DB_ROOT_PASSWORD', 'Process')
    try {
        [Environment]::SetEnvironmentVariable('DB_ROOT_USER', $DbRootUser, 'Process')
        [Environment]::SetEnvironmentVariable('DB_ROOT_PASSWORD', $dbPwd, 'Process')
        $cmdArgs = @('-Dfile.encoding=UTF-8', '-jar', $jar, 'db-run', '--sql', $Sql, '--user', $DbRootUser, '--password-env', 'DB_ROOT_PASSWORD')
        if ($Database) { $cmdArgs += @('--database', $Database) }
        $out = & $java @cmdArgs 2>$null | Out-String
        return @{ Code = $LASTEXITCODE; Output = $out.Trim() }
    } finally {
        [Environment]::SetEnvironmentVariable('DB_ROOT_USER', $savedUser, 'Process')
        [Environment]::SetEnvironmentVariable('DB_ROOT_PASSWORD', $savedPwd, 'Process')
    }
}

if ($Restore) {
    if ($RestoreFrom) {
        if (-not (Test-Path -LiteralPath $RestoreFrom)) {
            $cand = Join-Path $OutRoot $RestoreFrom
            if (Test-Path -LiteralPath $cand) { $RestoreFrom = $cand }
            else { Write-Error "备份清单不存在：`"$RestoreFrom`""; exit 1 }
        }
        $mf = Get-Content -LiteralPath $RestoreFrom -Raw -Encoding UTF8 | ConvertFrom-Json
        if (-not $DbDump -and $mf.database -and $mf.database.dump) { $DbDump = [string]$mf.database.dump }
        if (-not $Tdb2Backup -and $mf.tdb2 -and $mf.tdb2.dir) { $Tdb2Backup = [string]$mf.tdb2.dir }
    }
    if (-not $DbDump -and -not $Tdb2Backup) {
        Write-Error '恢复需要 -DbDump 或 -Tdb2Backup（或 -RestoreFrom 备份清单）'
        exit 2
    }
    if ($DbDump -and -not (Test-Path -LiteralPath $DbDump)) { Write-Error "数据库备份文件不存在：`"$DbDump`""; exit 1 }
    if ($Tdb2Backup -and -not (Test-Path -LiteralPath (Join-Path $Tdb2Backup 'Data-0001') -PathType Container)) {
        Write-Error "TDB2 备份目录无效（缺少 Data-0001 目录）：`"$Tdb2Backup`""
        exit 1
    }
    if ($DbDump -and (-not $dbPwd)) {
        Write-Error '恢复数据库需要环境变量 DB_ROOT_PASSWORD 或 onto/conf/db.admin.env'
        exit 2
    }

    # 恢复前必须停服务：检查全部服务端口释放
    $open = @()
    foreach ($port in @(3030, 8080, 7311, 7312, 7313, 7314, 7303, 7302, 7301)) {
        if (Test-TcpPort -Port $port -TimeoutMs 500) { $open += $port }
    }
    if ($open.Count -gt 0) {
        Write-Error ("恢复前需先停止全部服务（仍监听端口: {0}）。请先运行 stop-all.ps1" -f ($open -join ', '))
        exit 1
    }

    if ($DbDump) {
        Invoke-DbImportFromFile -SrcFile $DbDump
        # 恢复会按 dump 重建过程（DROP/CREATE PROCEDURE），过程级授权随 DROP 丢失；重授 onto_audit_app 执行权
        $g = Invoke-AdminSql -Sql "GRANT EXECUTE ON PROCEDURE ``$dbName``.sp_audit_append TO 'onto_audit_app'@'%'; FLUSH PRIVILEGES;"
        if ($g.Code -ne 0) { Write-Error "恢复后重授 sp_audit_append EXECUTE 失败：$($g.Output)"; exit 1 }
        $gv = Invoke-AdminSql -Sql "SHOW GRANTS FOR 'onto_audit_app'@'%';"
        if ($gv.Output -notmatch 'EXECUTE ON PROCEDURE') { Write-Error '恢复后授权校验失败：onto_audit_app 缺少 sp_audit_append 的 EXECUTE'; exit 1 }
        $cv = Invoke-AdminSql -Sql "SELECT CONCAT('t_project=',(SELECT COUNT(*) FROM t_project),' t_ext_fact=',(SELECT COUNT(*) FROM t_ext_fact),' t_user_token=',(SELECT COUNT(*) FROM t_user_token),' t_query_log=',(SELECT COUNT(*) FROM t_query_log),' t_audit_head=',(SELECT COUNT(*) FROM t_audit_head));" -Database $dbName
        Write-Host ("[restore] 数据库已从 `"$DbDump`" 恢复；行数核对：{0}；过程授权已复核" -f ($cv.Output -replace "`r?`n", ' '))
    }
    if ($Tdb2Backup) {
        $target = Join-Path $script:OntoRoot 'data\fuseki-data\onto_def'
        if (Test-Path -LiteralPath $target) {
            Remove-Item -LiteralPath $target -Recurse -Force
        }
        Copy-Item -LiteralPath $Tdb2Backup -Destination $target -Recurse -Force
        $dstData = Join-Path $target 'Data-0001'
        if (-not (Test-Path -LiteralPath $dstData -PathType Container)) { Write-Error "TDB2 恢复失败：目标缺少 Data-0001 目录（$dstData）"; exit 1 }
        $lock = Join-Path $target 'tdb.lock'
        if (Test-Path -LiteralPath $lock) { Remove-Item -LiteralPath $lock -Force }
        $h1 = Get-DirSha256 $Tdb2Backup
        $h2 = Get-DirSha256 $target
        if ($h1 -ne $h2) { Write-Error "TDB2 恢复后目录树 SHA-256 不一致（src=$h1 dst=$h2）"; exit 1 }
        Write-Host ("[restore] TDB2 已从 `"$Tdb2Backup`" 恢复到 `"$target`"；目录树 SHA-256={0}" -f $h2)
    }
    Write-Host '[restore] 恢复完成。请运行 start-all.ps1 启动全链并核验三元组/行数/C7-C8 审计链。'
    exit 0
}

# ---------------- 备份 ----------------
if (-not $dbPwd) {
    Write-Error '备份数据库需要 root 口令：请设置环境变量 DB_ROOT_PASSWORD 或创建本地 onto/conf/db.admin.env'
    exit 2
}
if (-not (Test-TcpPort -Port ([int]$dbPort) -TimeoutMs 1500 -Server $dbHost) -or -not (Test-DbAuth)) {
    Write-Error "远端数据库不可达或认证失败（${dbHost}:${dbPort}），无法备份；请检查 conf/db.env / 白名单 / 口令。"
    exit 1
}
if (-not (Test-Path -LiteralPath (Join-Path $Tdb2Source 'Data-0001'))) {
    Write-Error "TDB2 数据目录无效（缺少 Data-0001）：`"$Tdb2Source`""
    exit 1
}

$ts = Get-Date -Format 'yyyyMMdd-HHmmss'
$mysqlDir = Join-Path $OutRoot 'mysql'
$tdb2DirRoot = Join-Path $OutRoot 'tdb2'
$rollbackDir = Join-Path $OutRoot 'rollback'
foreach ($d in @($OutRoot, $mysqlDir, $tdb2DirRoot, $rollbackDir)) {
    if (-not (Test-Path -LiteralPath $d)) { New-Item -ItemType Directory -Path $d -Force | Out-Null }
}

# 1) mariadb-dump 远端 onto
$dumpFile = Join-Path $mysqlDir ("onto_$ts.sql")
Invoke-DbDumpToFile -DestFile $dumpFile
if (-not (Test-Path -LiteralPath $dumpFile)) { Write-Error 'dump 文件未生成'; exit 1 }
$dumpInfo = Get-Item -LiteralPath $dumpFile
if ($dumpInfo.Length -lt 1024) { Write-Error "dump 文件过小（$($dumpInfo.Length) B），备份失败"; exit 1 }
if (-not (Select-String -LiteralPath $dumpFile -Pattern 'CREATE TABLE' -Quiet)) {
    Write-Error 'dump 文件未包含 CREATE TABLE，备份无效'
    exit 1
}
$dumpHash = Get-FileSha256 $dumpFile

# 2) TDB2 目录
$tdbDest = Join-Path $tdb2DirRoot ("onto_def-$ts")
& robocopy $Tdb2Source $tdbDest /E /COPY:DAT /R:1 /W:1 /XF tdb.lock /NFL /NDL /NJH /NJS /NP | Out-Null
$rc = $LASTEXITCODE
if ($rc -ge 8) { Write-Error "TDB2 目录复制失败（robocopy exit=$rc）"; exit 1 }
$dataDest = Join-Path $tdbDest 'Data-0001'
if (-not (Test-Path -LiteralPath $dataDest -PathType Container)) { Write-Error "TDB2 备份缺少 Data-0001 目录：`"$tdbDest`""; exit 1 }
$tdbFiles = @(Get-ChildItem -LiteralPath $tdbDest -Recurse -File | ForEach-Object { $_.FullName.Substring($tdbDest.Length + 1) })
$tdbSize = (Get-ChildItem -LiteralPath $tdbDest -Recurse -File | Measure-Object -Property Length -Sum).Sum
$treeHash = Get-DirSha256 $tdbDest

# 3) manifest + latest
$manifest = [ordered]@{
    createdAt = (Get-Date).ToString('o')
    database  = [ordered]@{
        name   = $dbName
        host   = "${dbHost}:${dbPort}"
        dump   = $dumpFile
        bytes  = $dumpInfo.Length
        sha256 = $dumpHash
    }
    tdb2      = [ordered]@{
        dataset   = 'onto_def'
        dir       = $tdbDest
        files     = $tdbFiles
        bytes     = $tdbSize
        treeSha256 = $treeHash
        excluded  = @('tdb.lock（运行时锁文件，恢复后自动重建）')
    }
}
$manifestPath = Join-Path $OutRoot "manifest-$ts.json"
$manifest | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath $manifestPath -Encoding UTF8
Set-Content -LiteralPath (Join-Path $OutRoot 'latest.txt') -Value $ts -Encoding ASCII

Write-Host ("[backup] 完成 ts=$ts")
Write-Host ("  mysql : {0}（{1} B，SHA-256 {2}）" -f $dumpFile, $dumpInfo.Length, $dumpHash)
Write-Host ("  tdb2  : {0}（文件 {1} 个，{2} B，目录树 SHA-256 {3}）" -f $tdbDest, $tdbFiles.Count, $tdbSize, $treeHash)
Write-Host ("  manifest: {0}" -f $manifestPath)
exit 0
