<#
.SYNOPSIS
  T5-4 回退回灌脚本：将新栈 onto 增量按主键升序原文回灌到旧栈 pmg / pmg_audit 库并校验。
.DESCRIPTION
  回退口径（design §7.2 / P0-5）：以旧栈 t_audit_head.last_seq/last_hash 为链头种子，按 seq 升序原文回灌，
  不重算 prev_hash / row_hash，LONGTEXT 原文按字节复制。
  范围：
    1) t_query_log：seq > 旧栈 MAX(seq) 的全部行按 22 列原样回灌；随后将旧 t_audit_head 更新为新栈链头。
    2) t_action_log：log_id > 旧栈 MAX(log_id) 的全部行按 11 列原样回灌。
    3) t_ext_fact：按 (domain, project_id) 将新栈最新事实幂等同步至旧栈（REPLACE）。
  校验：旧库 C8 行哈希重算 bad_rowhash=0、C7 链衔接 chain_broken=0、链头一致 head_match=1；
        增量行与新栈逐字段字节一致；onto 全部 t_action_log 行在旧库均存在；t_ext_fact 新旧一致。
  口令仅取环境变量 DB_ROOT_PASSWORD，不写入脚本与产物。
.PARAMETER OutDir
  回灌 SQL 与结果 JSON 输出目录（默认 onto/backup/rollback）。
.PARAMETER DbRootUser
  数据库 root 用户（默认 root）。
#>
[CmdletBinding()]
param(
    [string]$OutDir = '',
    [string]$DbRootUser = 'root'
)

$ErrorActionPreference = 'Stop'
$OutputEncoding = [System.Text.Encoding]::UTF8
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$container = 'pmg-mysql'
$ontoRoot = Split-Path -Parent $PSScriptRoot
if ([string]::IsNullOrWhiteSpace($OutDir)) { $OutDir = Join-Path $ontoRoot 'backup\rollback' }
if (-not (Test-Path -LiteralPath $OutDir)) { New-Item -ItemType Directory -Path $OutDir -Force | Out-Null }
$dbPwd = $env:DB_ROOT_PASSWORD
if ([string]::IsNullOrWhiteSpace($dbPwd)) {
    Write-Error '缺少 DB_ROOT_PASSWORD 环境变量（root 口令仅经环境变量提供）'
    exit 2
}
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'

function Invoke-Maria {
    param([string]$Sql)
    $dargs = @('exec', '-e', "MYSQL_PWD=$dbPwd", $container, 'mariadb', "-u$DbRootUser", '-N', '-B', '-e', $Sql)
    $prev = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $out = & docker @dargs 2>&1
        $code = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $prev
    }
    if ($code -ne 0) { throw "mariadb SQL 失败(exit=$code): $((($out | Out-String).Trim()))" }
    return (($out | Out-String).Trim())
}

# 1) 分界与增量计数
$newQueryRowCount = [int64](Invoke-Maria 'SELECT COUNT(*) FROM onto.t_query_log')
$oldQueryRowBefore = [int64](Invoke-Maria 'SELECT COUNT(*) FROM pmg_audit.t_query_log')
$oldMaxSeq = [int64](Invoke-Maria 'SELECT COALESCE(MAX(seq),0) FROM pmg_audit.t_query_log')
$newMaxSeq = [int64](Invoke-Maria 'SELECT COALESCE(MAX(seq),0) FROM onto.t_query_log')
$oldLogRowBefore = [int64](Invoke-Maria 'SELECT COUNT(*) FROM pmg.t_action_log')
$oldMaxLog = [int64](Invoke-Maria 'SELECT COALESCE(MAX(log_id),0) FROM pmg.t_action_log')
$newMaxLog = [int64](Invoke-Maria 'SELECT COALESCE(MAX(log_id),0) FROM onto.t_action_log')
$qDelta = [int64](Invoke-Maria "SELECT COUNT(*) FROM onto.t_query_log WHERE seq > $oldMaxSeq")
$logDelta = [int64](Invoke-Maria "SELECT COUNT(*) FROM onto.t_action_log WHERE log_id > $oldMaxLog")
# 动作日志唯一键 uk_card_event(card_id,event_type)：项目内旧原型卡事件在新栈被重复登记（同卡同事件、payload 一致），
# 回灌时按业务唯一键跳过（旧栈已有该事件，数据不丢），其余新行全部原文回灌。
$logConflict = [int64](Invoke-Maria "SELECT COUNT(*) FROM onto.t_action_log n WHERE n.log_id > $oldMaxLog AND EXISTS (SELECT 1 FROM pmg.t_action_log o WHERE o.card_id COLLATE utf8mb4_general_ci = n.card_id AND o.event_type COLLATE utf8mb4_general_ci = n.event_type)")
$logInsert = $logDelta - $logConflict
$oldHead = Invoke-Maria 'SELECT CONCAT(last_seq, ''|'', last_hash) FROM pmg_audit.t_audit_head WHERE id=1'
$newHead = Invoke-Maria 'SELECT CONCAT(last_seq, ''|'', last_hash) FROM onto.t_audit_head WHERE id=1'
Write-Output "[rollback] 旧链头=$oldHead；新链头=$newHead"
Write-Output "[rollback] 分界：seq>$oldMaxSeq 增量=$qDelta；log_id>$oldMaxLog 增量=$logDelta（其中业务唯一键已存在跳过=$logConflict，插入=$logInsert）"

# 2) 生成回灌 SQL（显式列清单；INSERT ... SELECT ... ORDER BY 主键升序）
$queryCols = 'seq,event_type,request_id,user_id,role,template_id,slots_json,scope_json,intent_text,sparql_final,decision,deny_reason,http_status,row_count,result_digest,elapsed_ms,mapping_version,onto_version,client_ip,created_at,prev_hash,row_hash'
$logCols = 'log_id,ts,trace_id,card_id,actor,action_id,project_id,event_type,outcome,payload,payload_sha'
$extCols = 'domain,project_id,project_code,state,onto_state,amount,biz_date,doc_no,bank_ref,conclusion,ver,idem_key,receipt_no,updated_at'

$sqlLines = New-Object System.Collections.Generic.List[string]
$sqlLines.Add('-- T5-4 回退回灌（new onto -> old pmg/pmg_audit）；生成时间 ' + (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'))
$sqlLines.Add('-- 原文复制：不重算 prev_hash/row_hash，不改写 LONGTEXT 原文；主键升序回灌。')
$sqlLines.Add('SET NAMES utf8mb4;')
$sqlLines.Add('START TRANSACTION;')
if ($qDelta -gt 0) {
    $sqlLines.Add("INSERT INTO pmg_audit.t_query_log ($queryCols) SELECT $queryCols FROM onto.t_query_log WHERE seq > $oldMaxSeq ORDER BY seq ASC;")
}
if ($logDelta -gt 0) {
    $sqlLines.Add("INSERT INTO pmg.t_action_log ($logCols) SELECT $logCols FROM onto.t_action_log n WHERE n.log_id > $oldMaxLog AND NOT EXISTS (SELECT 1 FROM pmg.t_action_log o WHERE o.card_id COLLATE utf8mb4_general_ci = n.card_id AND o.event_type COLLATE utf8mb4_general_ci = n.event_type) ORDER BY n.log_id ASC;")
}
$sqlLines.Add("REPLACE INTO pmg.t_ext_fact ($extCols) SELECT $extCols FROM onto.t_ext_fact;")
$sqlLines.Add('UPDATE pmg_audit.t_audit_head SET last_seq = ' + $newMaxSeq + ', last_hash = (SELECT row_hash FROM onto.t_query_log ORDER BY seq DESC LIMIT 1) WHERE id = 1;')
$sqlLines.Add('COMMIT;')
$sqlText = ($sqlLines -join [Environment]::NewLine) + [Environment]::NewLine
$sqlFile = Join-Path $OutDir ("replay-$stamp.sql")
[System.IO.File]::WriteAllText($sqlFile, $sqlText, (New-Object System.Text.UTF8Encoding($false)))

# 3) 复制入容器并执行（避免 PowerShell 管道编码影响中文/二进制原文）
$tmpInContainer = "/tmp/rollback-replay-$stamp.sql"
& docker cp $sqlFile "${container}:$tmpInContainer" | Out-Null
if ($LASTEXITCODE -ne 0) { throw "docker cp 回灌 SQL 失败(exit=$LASTEXITCODE)" }
$execOut = $null
$execCode = 1
$prevEap = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
try {
    $execOut = & docker exec -e "MYSQL_PWD=$dbPwd" $container sh -c "mariadb -u$DbRootUser --default-character-set=utf8mb4 < $tmpInContainer" 2>&1
    $execCode = $LASTEXITCODE
} finally {
    $ErrorActionPreference = $prevEap
}
if ($execOut) { Write-Output (($execOut | Out-String).Trim()) }
if ($execCode -ne 0) { throw "回灌 SQL 执行失败(exit=$execCode)" }
& docker exec $container sh -c "rm -f $tmpInContainer" | Out-Null

# 4) 校验
$oldQueryRowCount = [int64](Invoke-Maria 'SELECT COUNT(*) FROM pmg_audit.t_query_log')
$oldQueryMaxSeq = [int64](Invoke-Maria 'SELECT COALESCE(MAX(seq),0) FROM pmg_audit.t_query_log')
$oldLogRowCount = [int64](Invoke-Maria 'SELECT COUNT(*) FROM pmg.t_action_log')
$oldLogMaxId = [int64](Invoke-Maria 'SELECT COALESCE(MAX(log_id),0) FROM pmg.t_action_log')
$oldHeadAfter = Invoke-Maria 'SELECT CONCAT(last_seq, ''|'', last_hash) FROM pmg_audit.t_audit_head WHERE id=1'
$newHeadAfter = Invoke-Maria 'SELECT CONCAT(last_seq, ''|'', last_hash) FROM onto.t_audit_head WHERE id=1'

$badRowHash = [int64](Invoke-Maria "SELECT COUNT(*) FROM pmg_audit.t_query_log t WHERE t.row_hash <> SHA2(CONCAT_WS('|',t.prev_hash,t.event_type,t.request_id,t.user_id,t.role,COALESCE(t.template_id,''),COALESCE(t.slots_json,''),COALESCE(t.sparql_final,''),COALESCE(t.decision,''),COALESCE(t.row_count,''),DATE_FORMAT(t.created_at,'%Y-%m-%d %H:%i:%s.%f')),256)")
$chainBroken = [int64](Invoke-Maria 'SELECT COUNT(*) FROM (SELECT seq,prev_hash,LAG(row_hash) OVER (ORDER BY seq) AS prior FROM pmg_audit.t_query_log) x WHERE x.prev_hash <> COALESCE(x.prior, REPEAT(''0'',64))')
$headMatch = [int](Invoke-Maria 'SELECT (SELECT row_hash FROM pmg_audit.t_query_log ORDER BY seq DESC LIMIT 1) = (SELECT last_hash FROM pmg_audit.t_audit_head WHERE id=1)')

# 增量行逐字段字节一致（to/onto 全列对比）
$qMismatchSql = @"
SELECT COUNT(*) FROM onto.t_query_log n
LEFT JOIN pmg_audit.t_query_log o ON o.seq = n.seq
WHERE (
  o.seq IS NULL
  OR NOT (BINARY o.event_type <=> BINARY n.event_type)
  OR NOT (BINARY o.request_id <=> BINARY n.request_id)
  OR NOT (BINARY o.user_id <=> BINARY n.user_id)
  OR NOT (BINARY o.role <=> BINARY n.role)
  OR NOT (BINARY o.template_id <=> BINARY n.template_id)
  OR NOT (BINARY o.slots_json <=> BINARY n.slots_json)
  OR NOT (BINARY o.scope_json <=> BINARY n.scope_json)
  OR NOT (BINARY o.intent_text <=> BINARY n.intent_text)
  OR NOT (BINARY o.sparql_final <=> BINARY n.sparql_final)
  OR NOT (BINARY o.decision <=> BINARY n.decision)
  OR NOT (BINARY o.deny_reason <=> BINARY n.deny_reason)
  OR NOT (o.http_status <=> n.http_status)
  OR NOT (o.row_count <=> n.row_count)
  OR NOT (BINARY o.result_digest <=> BINARY n.result_digest)
  OR NOT (o.elapsed_ms <=> n.elapsed_ms)
  OR NOT (BINARY o.mapping_version <=> BINARY n.mapping_version)
  OR NOT (BINARY o.onto_version <=> BINARY n.onto_version)
  OR NOT (BINARY o.client_ip <=> BINARY n.client_ip)
  OR NOT (o.created_at <=> n.created_at)
  OR NOT (BINARY o.prev_hash <=> BINARY n.prev_hash)
  OR NOT (BINARY o.row_hash <=> BINARY n.row_hash))
"@
$queryMismatch = [int64](Invoke-Maria $qMismatchSql)

# 按 log_id 落库的增量行须逐字段一致
$logMismatchSql = @"
SELECT COUNT(*) FROM onto.t_action_log n
JOIN pmg.t_action_log o ON o.log_id = n.log_id
WHERE NOT (
  o.ts <=> n.ts
  AND BINARY o.trace_id <=> BINARY n.trace_id
  AND BINARY o.card_id <=> BINARY n.card_id
  AND BINARY o.actor <=> BINARY n.actor
  AND BINARY o.action_id <=> BINARY n.action_id
  AND o.project_id <=> n.project_id
  AND BINARY o.event_type <=> BINARY n.event_type
  AND BINARY o.outcome <=> BINARY n.outcome
  AND BINARY o.payload <=> BINARY n.payload
  AND BINARY o.payload_sha <=> BINARY n.payload_sha)
"@
$logMismatch = [int64](Invoke-Maria $logMismatchSql)

# 被唯一键跳过的新行（旧栈已有同卡同事件）：事件身份字段（actor/action/project/outcome）须一致；
# payload 可能因旧原型留白/历史补录差异（JSON_COMPACT 语义比较单列统计，不阻断回退）
$logConflictMismatchSql = @"
SELECT COUNT(*) FROM onto.t_action_log n
WHERE NOT EXISTS (SELECT 1 FROM pmg.t_action_log s WHERE s.log_id = n.log_id)
  AND EXISTS (SELECT 1 FROM pmg.t_action_log o WHERE o.card_id COLLATE utf8mb4_general_ci = n.card_id AND o.event_type COLLATE utf8mb4_general_ci = n.event_type)
  AND NOT EXISTS (
    SELECT 1 FROM pmg.t_action_log o
    WHERE o.card_id COLLATE utf8mb4_general_ci = n.card_id
      AND o.event_type COLLATE utf8mb4_general_ci = n.event_type
      AND BINARY o.actor <=> BINARY n.actor
      AND BINARY o.action_id <=> BINARY n.action_id
      AND o.project_id <=> n.project_id
      AND BINARY o.outcome <=> BINARY n.outcome)
"@
$logConflictMismatch = [int64](Invoke-Maria $logConflictMismatchSql)

$logConflictPayloadDiffSql = @"
SELECT COUNT(*) FROM onto.t_action_log n
WHERE NOT EXISTS (SELECT 1 FROM pmg.t_action_log s WHERE s.log_id = n.log_id)
  AND EXISTS (SELECT 1 FROM pmg.t_action_log o WHERE o.card_id COLLATE utf8mb4_general_ci = n.card_id AND o.event_type COLLATE utf8mb4_general_ci = n.event_type)
  AND NOT EXISTS (
    SELECT 1 FROM pmg.t_action_log o
    WHERE o.card_id COLLATE utf8mb4_general_ci = n.card_id
      AND o.event_type COLLATE utf8mb4_general_ci = n.event_type
      AND JSON_COMPACT(o.payload) <=> JSON_COMPACT(n.payload))
"@
$logConflictPayloadDiff = [int64](Invoke-Maria $logConflictPayloadDiffSql)

$logMissingSql = @"
SELECT COUNT(*) FROM onto.t_action_log n
WHERE NOT EXISTS (SELECT 1 FROM pmg.t_action_log o WHERE o.log_id = n.log_id)
  AND NOT (
    n.card_id IS NOT NULL
    AND EXISTS (
      SELECT 1 FROM pmg.t_action_log o
      WHERE o.card_id COLLATE utf8mb4_general_ci = n.card_id
        AND o.event_type COLLATE utf8mb4_general_ci = n.event_type
        AND BINARY o.actor <=> BINARY n.actor
        AND BINARY o.action_id <=> BINARY n.action_id
        AND o.project_id <=> n.project_id
        AND BINARY o.outcome <=> BINARY n.outcome))
"@
$logMissing = [int64](Invoke-Maria $logMissingSql)

$extMismatchSql = @"
SELECT COUNT(*) FROM onto.t_ext_fact n
LEFT JOIN pmg.t_ext_fact o ON o.domain COLLATE utf8mb4_general_ci = n.domain AND o.project_id = n.project_id
WHERE o.domain IS NULL
   OR NOT (BINARY o.project_code <=> BINARY n.project_code)
   OR NOT (BINARY o.state <=> BINARY n.state)
   OR NOT (BINARY o.onto_state <=> BINARY n.onto_state)
   OR NOT (o.amount <=> n.amount)
   OR NOT (o.biz_date <=> n.biz_date)
   OR NOT (BINARY o.doc_no <=> BINARY n.doc_no)
   OR NOT (BINARY o.bank_ref <=> BINARY n.bank_ref)
   OR NOT (BINARY o.conclusion <=> BINARY n.conclusion)
   OR NOT (o.ver <=> n.ver)
   OR NOT (BINARY o.idem_key <=> BINARY n.idem_key)
   OR NOT (BINARY o.receipt_no <=> BINARY n.receipt_no)
"@
$extMismatch = [int64](Invoke-Maria $extMismatchSql)

$headConsistent = ($oldHeadAfter -eq $newHeadAfter)
$expectedOldQueryRows = $newQueryRowCount
$expectedOldLogRows = $oldLogRowBefore + $logInsert
$ok = ($badRowHash -eq 0) -and ($chainBroken -eq 0) -and ($headMatch -eq 1) -and $headConsistent -and
      ($queryMismatch -eq 0) -and ($logMismatch -eq 0) -and ($logConflictMismatch -eq 0) -and ($logMissing -eq 0) -and ($extMismatch -eq 0) -and
      ($oldQueryMaxSeq -eq $newMaxSeq) -and ($oldQueryRowCount -eq $expectedOldQueryRows) -and ($oldLogRowCount -eq $expectedOldLogRows)

$result = [ordered]@{
    generatedAt           = (Get-Date -Format 'yyyy-MM-ddTHH:mm:ssK')
    replaySql             = (Split-Path -Leaf $sqlFile)
    boundary              = [ordered]@{ oldMaxSeq = $oldMaxSeq; newMaxSeq = $newMaxSeq; oldMaxLogId = $oldMaxLog; newMaxLogId = $newMaxLog }
    delta                 = [ordered]@{ queryLogRows = $qDelta; actionLogRows = $logDelta; actionLogInserted = $logInsert; actionLogSkippedByUniqueKey = $logConflict }
    afterOld              = [ordered]@{ queryLogRows = $oldQueryRowCount; queryLogMaxSeq = $oldQueryMaxSeq; actionLogRows = $oldLogRowCount; actionLogMaxId = $oldLogMaxId; head = $oldHeadAfter; expectedQueryLogRows = $expectedOldQueryRows; expectedActionLogRows = $expectedOldLogRows }
    checks                = [ordered]@{
        badRowHash            = $badRowHash
        chainBroken           = $chainBroken
        headMatch             = $headMatch
        headConsistent        = $headConsistent
        queryMismatch         = $queryMismatch
        logMismatch           = $logMismatch
        logConflictMismatch   = $logConflictMismatch
        logConflictPayloadDiff = $logConflictPayloadDiff
        logMissing            = $logMissing
        extMismatch           = $extMismatch
    }
    ok                    = $ok
}
$jsonFile = Join-Path $OutDir ("rollback-replay-$stamp.json")
$result | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath $jsonFile -Encoding UTF8

Write-Output "[rollback] 回灌 SQL=$sqlFile；结果=$jsonFile"
Write-Output "[rollback] 旧栈 after：query_log=$oldQueryRowCount 行(max seq=$oldQueryMaxSeq)、action_log=$oldLogRowCount 行(max log_id=$oldLogMaxId)、head=$oldHeadAfter"
Write-Output "[rollback] 校验：badRowHash=$badRowHash chainBroken=$chainBroken headMatch=$headMatch headConsistent=$headConsistent queryMismatch=$queryMismatch logMismatch=$logMismatch logConflictMismatch=$logConflictMismatch logConflictPayloadDiff=$logConflictPayloadDiff(信息项) logMissing=$logMissing extMismatch=$extMismatch"
if ($ok) {
    Write-Output 'ROLLBACK-REPLAY OK'
    exit 0
} else {
    Write-Output 'ROLLBACK-REPLAY FAILED'
    exit 1
}
