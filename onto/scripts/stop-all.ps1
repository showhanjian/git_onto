<#
.SYNOPSIS
    Onto 本体平台全链停止脚本（T5-2 / N2）。
.DESCRIPTION
    按启动链逆序停止 6 个 JVM 服务：
      onto_context → onto_instances → onto_actions → onto_connectors → Ontop → Fuseki
    复用 onto/scripts/onto-services.ps1：支持 WinSW 服务模式（<Service>.exe stopwait）与
    控制台回退模式（按 PID 文件终止进程），逐个校验服务端口已释放；
    任一失败记录并继续停止其余服务，最终以非零退出。
    N2：数据库为远端 MySQL（不在本机托管），本脚本只停本机 6 个服务，不影响远端数据库。
.EXAMPLE
    stop-all.ps1
.NOTES
    文件编码：UTF-8 with BOM；路径参数一律双引号。
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$OutputEncoding = [System.Text.Encoding]::UTF8
. (Join-Path $PSScriptRoot 'onto-services.ps1')

$mode = Get-ServiceRunMode
Write-OntoLog 'INFO' "stop-all 运行模式=$mode"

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

Write-OntoLog 'INFO' '远端数据库不受 stop-all 影响（不执行任何数据库停止操作）'

if ($failed) {
    Write-OntoLog 'ERROR' 'stop-all 存在失败项（可能有残留监听或进程）'
    exit 1
}
Write-OntoLog 'INFO' 'stop-all 完成：6 个服务已逆序停止，端口全部释放（远端数据库保持运行）'
exit 0
