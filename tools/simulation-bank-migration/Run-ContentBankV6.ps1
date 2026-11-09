[CmdletBinding()]
param(
    [ValidateSet('Check','Migrate','Upgrade')][string]$Mode='Check',
    [string]$ContentRoot='',
    [string]$AuditRoot='D:\DTS-audits\simulation-content-v6-upgrade',
    [string]$CheckAudit='', [string]$Container='', [string]$PythonExe=''
)
$ErrorActionPreference='Stop'
if(-not $ContentRoot){$ContentRoot=(Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path}
$DtsPython=if($PythonExe){(Get-Item -LiteralPath $PythonExe -ErrorAction Stop).FullName}else{(Get-Command python -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source}
$DtsV6BaseArgs=@('--root',$ContentRoot,'--audit-root',$AuditRoot)
if($Container){$DtsV6BaseArgs+=@('--container',$Container)}
$DtsV6Runner=Join-Path $PSScriptRoot 'Run-ContentBankV6.py'
if($Mode -eq 'Upgrade'){
    $DtsCheckOutput = & $DtsPython $DtsV6Runner @DtsV6BaseArgs --mode check
    $DtsCheckExit = $LASTEXITCODE
    $DtsCheckOutput | Write-Output
    if($DtsCheckExit -ne 0){throw 'Check failed. No migration was requested. Send result JSON and indicated log.'}
    $DtsCheckRecord = ($DtsCheckOutput -join [Environment]::NewLine) | ConvertFrom-Json
    if($DtsCheckRecord.Passed -ne $true -or -not $DtsCheckRecord.AuditPath){throw 'Passing Check audit is required before migration.'}
    & $DtsPython $DtsV6Runner @DtsV6BaseArgs --mode migrate --check-audit $DtsCheckRecord.AuditPath
}else{
    $DtsV6Args=@('--mode',$Mode.ToLowerInvariant())
    if($CheckAudit){$DtsV6Args+=@('--check-audit',$CheckAudit)}
    & $DtsPython $DtsV6Runner @DtsV6BaseArgs @DtsV6Args
}
if($LASTEXITCODE -ne 0){throw 'V6 upgrade step stopped. Send result JSON and indicated log; do not modify Flyway history manually.'}
