param([Parameter(Mandatory)][string]$Jar)

$ErrorActionPreference = 'Stop'
$lab = 'C:\vitaminmcp-lab'
$out = "$lab\out"
New-Item -ItemType Directory -Force $out | Out-Null
Copy-Item $Jar "$lab\mcp-server.jar"
Copy-Item "$PSScriptRoot\Rights.java" "$lab\Rights.java"
icacls $lab /grant '*S-1-5-32-545:(OI)(CI)M' | Out-Null
$java = "$env:JAVA_HOME\bin\java.exe"
$found = [System.Collections.Generic.List[string]]::new()
$working = [System.Collections.Generic.List[string]]::new()

function Say([string]$line) {
    Write-Host $line
    $found.Add($line)
}

function New-Probe([string]$name) {
    $file = "$lab\$name.cmd"
    @(
        '@echo off'
        "`"$java`" -cp $lab\mcp-server.jar $lab\Rights.java $out\$name.txt > $out\$name.log 2>&1"
        "echo %ERRORLEVEL% > $out\$name.done"
    ) | Set-Content -Encoding ascii $file
    $file
}

function Read-Probe([string]$name, [string]$how) {
    $until = (Get-Date).AddSeconds(150)
    while (-not (Test-Path "$out\$name.done") -and (Get-Date) -lt $until) {
        Start-Sleep -Milliseconds 500
    }
    if (-not (Test-Path "$out\$name.done")) {
        Say "${how}: the probe never finished"
        return
    }
    if (-not (Test-Path "$out\$name.txt")) {
        Say "${how}: the probe failed: $(Get-Content -Raw "$out\$name.log")"
        return
    }
    $report = Get-Content "$out\$name.txt"
    foreach ($line in $report) {
        Say "${how}: $line"
    }
    if ($report -contains 'integrity=S-1-16-8192' -and ($report -match '^launcher=LAUNCHER_NOT_FOUND')) {
        $working.Add($how)
    }
}

function Invoke-Way([string]$how, [scriptblock]$body) {
    try {
        & $body
    } catch {
        Say "${how}: could not be tried: $($_.Exception.Message)"
    }
}

Invoke-Way 'as the job runs' {
    $file = New-Probe 'plain'
    & cmd.exe /d /c $file
    Read-Probe 'plain' 'as the job runs'
}

Invoke-Way 'runas trustlevel' {
    $file = New-Probe 'trust'
    $said = & runas.exe /trustlevel:0x20000 $file 2>&1
    Say "runas trustlevel: exit=$LASTEXITCODE $said"
    Read-Probe 'trust' 'runas trustlevel'
}

$name = 'vitaminmcp-lab'
$secret = 'Aa1!' + [guid]::NewGuid().ToString('N').Substring(0, 20)
Write-Host "::add-mask::$secret"

Invoke-Way 'local user' {
    $secure = ConvertTo-SecureString $secret -AsPlainText -Force
    New-LocalUser -Name $name -Password $secure -AccountNeverExpires | Out-Null
    Add-LocalGroupMember -SID 'S-1-5-32-545' -Member $name
    Say "local user: made"
}

Invoke-Way 'local user with Start-Process' {
    $file = New-Probe 'credential'
    $secure = ConvertTo-SecureString $secret -AsPlainText -Force
    $who = [pscredential]::new("$env:COMPUTERNAME\$name", $secure)
    Start-Process -FilePath $file -Credential $who -LoadUserProfile -WorkingDirectory $lab -Wait `
        -RedirectStandardOutput "$out\credential.pipe" -RedirectStandardError "$out\credential.errors"
    Read-Probe 'credential' 'local user with Start-Process'
}

Invoke-Way 'local user with a scheduled task' {
    $file = New-Probe 'task'
    $said = & schtasks.exe /create /tn $name /tr $file /sc once /st 23:59 /ru "$env:COMPUTERNAME\$name" /rp $secret /rl limited /f 2>&1
    Say "local user with a scheduled task: create exit=$LASTEXITCODE $said"
    $said = & schtasks.exe /run /tn $name 2>&1
    Say "local user with a scheduled task: run exit=$LASTEXITCODE $said"
    Read-Probe 'task' 'local user with a scheduled task'
}

if ($working.Count -gt 0) {
    Say "medium integrity, and the launcher goes past its refusal: $($working -join ', ')"
} else {
    Say 'no way gave medium integrity'
}
Add-Content -Path $env:GITHUB_STEP_SUMMARY -Value (@('```') + $found + @('```'))
Set-Content -Path 'integrity.txt' -Value $found
if ($working.Count -eq 0) {
    exit 1
}
