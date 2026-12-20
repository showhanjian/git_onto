<#
.SYNOPSIS
    Onto 本体平台全链停止脚本（T5-2）。
.DESCRIPTION
    按启动链逆序停止 6 个 JVM 服务：
      OntoContext → OntoInstances → OntoActions → OntoConnectors → Ontop → Fuseki
    复用 onto/scripts/onto-services.ps1：支持 WinSW 服务模式（<Service>.exe stopwait）与
    控制台回退模式（按 PID 文件终止进程），逐个校验服务端口已释放；
    任一失败记录并继续停止其余服务，最终以非零退出。
    默认保留 MariaDB 容器 pmg-mysql 运行；-IncludeContainer 时在 6 服务停止后执行 docker stop pmg-mysql。
.PARAMETER IncludeContainer
    停止 6 个服务后再停止 MariaDB 容器 pmg-mysql（维护/完整回滚窗口使用）。
.EXAMPLE
    powershell -ExecutionPolicy Bypass -File "D:\My_play\业务本体mcp研究\onto\scripts\stop-all.ps1"
    powershell -ExecutionPolicy Bypass -File "D:\My_play\业务本体mcp研究\onto\scripts\stop-all.ps1" -IncludeContainer
.NOTES
    文件编码：UTF-8 with BOM；路径参数一律双引号。
#>
[CmdletBinding()]
param(
    [switch]$IncludeContainer
)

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

if ($IncludeContainer) {
    try {
        $status = Get-ContainerStatus
        if ($status -eq 'running') {
            Write-OntoLog 'INFO' '停止容器 pmg-mysql ...'
            docker stop pmg-mysql 2>&1 | Out-Null
        }
        $after = Get-ContainerStatus
        if ($after -ne 'exited' -and $after -ne 'stopped' -and $after -ne 'created') {
            throw "容器停止后状态异常：$after"
        }
        Write-OntoLog 'INFO' "pmg-mysql 容器已停止（状态=$after）"
    } catch {
        $failed = $true
        Write-OntoLog 'ERROR' "停止容器 pmg-mysql 失败：$($_.Exception.Message)"
    }
} else {
    Write-OntoLog 'INFO' '保留 pmg-mysql 容器运行（如需一并停止请加 -IncludeContainer）'
}

if ($failed) {
    Write-OntoLog 'ERROR' 'stop-all 存在失败项（可能有残留监听或进程）'
    exit 1
}
Write-OntoLog 'INFO' 'stop-all 完成：6 个服务已逆序停止，端口全部释放'
exit 0
