<#
.SYNOPSIS
    Onto 本体平台健康检查聚合脚本（T5-2 / N2）。
.DESCRIPTION
    聚合检查 7 个常驻运行单元：
      MySQL 远端数据库（DB_HOST:DB_PORT TCP + onto_admin db-ping 认证探测）
      Fuseki（/$/ping 200 + onto-def 三元组计数）
      Ontop（/sparql 查询 200 + Project 计数）
      onto_connectors（7311–7314 /health 200 且 ok=true）
      onto_actions（7303 /health 200 且 ok=true）
      onto_instances（7302 /health 200 且 ok=true）
      onto_context（7301 /health 200 且 ok=true）
    全部 UP 返回 0；任一 DOWN 返回 1。MCP（stdio）为按需单元不在此检查。
.EXAMPLE
    healthcheck.ps1
.NOTES
    文件编码：UTF-8 with BOM；路径参数一律双引号。
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$OutputEncoding = [System.Text.Encoding]::UTF8
$ProgressPreference = 'SilentlyContinue'
. (Join-Path $PSScriptRoot 'onto-services.ps1')

function Get-SparqlCount {
    param([string]$Url, [string]$Query)
    try {
        $q = [uri]::EscapeDataString($Query)
        $r = Invoke-WebRequest -UseBasicParsing -Uri ($Url + '?query=' + $q) -Headers @{ Accept = 'application/sparql-results+json' } -TimeoutSec 6
        if ($r.StatusCode -ne 200) { return $null }
        $txt = Get-ResponseText $r
        $j = $txt | ConvertFrom-Json
        if ($j.results -and $j.results.bindings -and $j.results.bindings.Count -gt 0) {
            return [string]$j.results.bindings[0].c.value
        }
        return $null
    } catch {
        return $null
    }
}

$rows = @()
$failed = @()

# 1. 远端 MySQL（conf/db.env；TCP + TLS/认证探测）
$dbCfg = Get-OntoDbConfig
$dbHost = [string]$dbCfg['DB_HOST']
$dbPort = [int]$dbCfg['DB_PORT']
$dbTcp = Test-TcpPort -Port $dbPort -TimeoutMs 1500 -Server $dbHost
$dbPing = $false
if ($dbTcp) { $dbPing = Test-DbAuth }
if ($dbTcp -and $dbPing) {
    $rows += [pscustomobject]@{ Unit = 'MySQL'; Status = 'UP'; Detail = "host=${dbHost}:${dbPort} tcp=open ping=ok" }
} else {
    $rows += [pscustomobject]@{ Unit = 'MySQL'; Status = 'DOWN'; Detail = "host=${dbHost}:${dbPort} tcp=$dbTcp ping=$dbPing" }
    $failed += 'MySQL'
}

# 2-7. 6 个常驻服务
foreach ($svc in $script:ServiceChain) {
    $ok = Test-Health -Name $svc
    $detail = ''
    if ($ok) {
        switch ($svc) {
            'Fuseki' {
                $c = Get-SparqlCount -Url 'http://127.0.0.1:3030/onto-def/sparql' -Query 'SELECT (COUNT(*) AS ?c) WHERE { ?s ?p ?o }'
                $detail = "ping=200 triples=$c"
            }
            'Ontop' {
                $c = Get-SparqlCount -Url 'http://127.0.0.1:8080/sparql' -Query 'PREFIX pm: <http://example.org/pmg#> SELECT (COUNT(*) AS ?c) WHERE { ?s a pm:Project }'
                $detail = "sparql=200 projects=$c"
            }
            'onto_connectors' {
                $detail = 'health[7311-7314]=200 ok=true'
            }
            'onto_actions' { $detail = 'health[7303]=200 ok=true' }
            'onto_instances' { $detail = 'health[7302]=200 ok=true' }
            'onto_context' { $detail = 'health[7301]=200 ok=true' }
        }
        $rows += [pscustomobject]@{ Unit = $svc; Status = 'UP'; Detail = $detail }
    } else {
        $ports = ($script:ServicePorts[$svc] -join ',')
        $rows += [pscustomobject]@{ Unit = $svc; Status = 'DOWN'; Detail = "ports=$ports health 未通过" }
        $failed += $svc
    }
}

$stamp = Get-Date -Format 'yyyy-MM-dd HH:mm:ss'
Write-Host "Onto 健康检查聚合 @ $stamp"
$rows | Format-Table -AutoSize | Out-String | Write-Host
if ($failed.Count -eq 0) {
    Write-Host "HEALTHCHECK OK ($($rows.Count)/$($rows.Count) UP)  [MCP 为按需 stdio，不在常驻检查范围]"
    exit 0
}
Write-Host ("HEALTHCHECK FAILED：{0} DOWN -> {1}" -f $failed.Count, ($failed -join ', '))
exit 1
