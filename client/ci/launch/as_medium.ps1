$ErrorActionPreference = 'Stop'
if ($args.Count -lt 3 -or $args[0] -ne '-Way') {
    throw 'usage: as_medium.ps1 -Way <way> <command> [argument ...]'
}
$way = $args[1]
$command = @($args[2..($args.Count - 1)])
$command[0] = $command[0] -replace '^\./gradlew$', "$PWD\gradlew.bat"

$lab = 'C:\vitaminmcp-medium'
New-Item -ItemType Directory -Force $lab | Out-Null
foreach ($folder in $lab, "$PWD", $env:RUNNER_TEMP) {
    icacls $folder /grant '*S-1-5-32-545:(OI)(CI)M' | Out-Null
}
$quoted = ($command | ForEach-Object { '"' + $_ + '"' }) -join ' '
$lines = @('@echo off')
foreach ($variable in Get-ChildItem env: | Where-Object { $_.Name -match '^(JAVA_HOME|RUNNER_|MESA_DIR|GALLIUM_)' }) {
    $lines += "set `"$($variable.Name)=$($variable.Value)`""
}
$lines += "cd /d `"$PWD`""
$lines += "call $quoted > `"$lab\output.log`" 2>&1"
$lines += "echo %ERRORLEVEL% > `"$lab\done`""
$file = "$lab\run.cmd"
Set-Content -Encoding ascii $file $lines

$name = 'vitaminmcp-lab'
$secret = 'Aa1!' + [guid]::NewGuid().ToString('N').Substring(0, 20)
Write-Host "::add-mask::$secret"
if ($way -like 'local user*') {
    New-LocalUser -Name $name -Password (ConvertTo-SecureString $secret -AsPlainText -Force) -AccountNeverExpires | Out-Null
    Add-LocalGroupMember -SID 'S-1-5-32-545' -Member $name
}
switch ($way) {
    'runas trustlevel' {
        & runas.exe /trustlevel:0x20000 $file | Out-Host
    }
    'local user with Start-Process' {
        $who = [pscredential]::new("$env:COMPUTERNAME\$name", (ConvertTo-SecureString $secret -AsPlainText -Force))
        Start-Process -FilePath $file -Credential $who -LoadUserProfile -WorkingDirectory $lab `
            -RedirectStandardOutput "$lab\pipe.log" -RedirectStandardError "$lab\errors.log"
    }
    'local user with a scheduled task' {
        & schtasks.exe /create /tn $name /tr $file /sc once /st 23:59 /ru "$env:COMPUTERNAME\$name" /rp $secret /rl limited /f | Out-Host
        & schtasks.exe /run /tn $name | Out-Host
    }
    default {
        throw "unknown way to medium integrity: $way"
    }
}

$until = (Get-Date).AddMinutes(45)
while (-not (Test-Path "$lab\done") -and (Get-Date) -lt $until) {
    Start-Sleep -Seconds 2
}
if (Test-Path "$lab\output.log") {
    Get-Content "$lab\output.log"
}
if (-not (Test-Path "$lab\done")) {
    Write-Host 'the command did not end at medium integrity'
    exit 1
}
exit [int](Get-Content "$lab\done").Trim()
