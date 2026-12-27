param(
    [Parameter(Mandatory)][string]$Way,
    [Parameter(Mandatory)][string]$ArgumentsFile,
    [Parameter(Mandatory)][int]$Minutes,
    [string]$Directory = $PWD.Path,
    [string]$PrivateHome,
    [switch]$AdministrativeShare
)

$ErrorActionPreference = 'Stop'
if ($Way -ne 'local user with Start-Process') {
    throw "unknown way to medium integrity: $Way"
}
$command = @(Get-Content -Encoding utf8 $ArgumentsFile)
$command[0] = $command[0] -replace '^\./gradlew$', "$PWD\gradlew.bat"

$name = 'vitaminmcp-lab'
$secret = ConvertTo-SecureString ('Aa1!' + [guid]::NewGuid().ToString('N').Substring(0, 20)) -AsPlainText -Force
if (Get-LocalUser -Name $name -ErrorAction SilentlyContinue) {
    Set-LocalUser -Name $name -Password $secret
} else {
    New-LocalUser -Name $name -Password $secret -AccountNeverExpires | Out-Null
    Add-LocalGroupMember -SID 'S-1-5-32-545' -Member $name
}
$sid = (Get-LocalUser -Name $name).SID.Value

$lab = 'C:\vitaminmcp-medium'
New-Item -ItemType Directory -Force $lab | Out-Null
$gradle = "$env:USERPROFILE\.gradle"
foreach ($folder in $lab, "$PWD", $env:RUNNER_TEMP, $gradle) {
    if (Test-Path $folder) {
        icacls $folder /grant "*${sid}:(OI)(CI)M" /Q | Out-Host
        if ($LASTEXITCODE -ne 0) {
            throw "icacls could not give the local user $folder"
        }
    }
}
if ($AdministrativeShare) {
    net share 'C$' /delete /y | Out-Host
    net share 'C$=C:\' "/grant:$name,FULL" | Out-Host
    if ($LASTEXITCODE -ne 0) {
        throw 'could not share the drive with the local user'
    }
}

$userFolder = "$env:SystemDrive\Users\$name"
$system = "$env:SystemRoot\System32"
$set = [ordered]@{
    USERNAME     = $name
    USERPROFILE  = $userFolder
    HOMEDRIVE    = $env:SystemDrive
    HOMEPATH     = "\Users\$name"
    APPDATA      = "$userFolder\AppData\Roaming"
    LOCALAPPDATA = "$userFolder\AppData\Local"
    TEMP         = "$userFolder\AppData\Local\Temp"
    TMP          = "$userFolder\AppData\Local\Temp"
    GRADLE_USER_HOME = $gradle
}
foreach ($variable in Get-ChildItem env: | Where-Object { $_.Name -match '^(PATH|CI|JAVA_HOME.*|RUNNER_TEMP|RUNNER_OS|MESA_DIR|GITHUB_ACTIONS|GITHUB_WORKSPACE|GITHUB_STEP_SUMMARY)$' }) {
    $set[$variable.Name] = $variable.Value
}
$lines = @('@echo off')
foreach ($entry in $set.GetEnumerator()) {
    $lines += "set `"$($entry.Key)=$($entry.Value)`""
}
$quoted = ($command | ForEach-Object { '"' + $_ + '"' }) -join ' '
$lines += @(
    "if not exist `"%APPDATA%`" mkdir `"%APPDATA%`""
    "if not exist `"%TEMP%`" mkdir `"%TEMP%`""
    "$system\whoami.exe /user > `"$lab\output.log`" 2>&1"
    "$system\whoami.exe /user | $system\findstr.exe /c:`"$sid`" > nul || goto wrong"
    "$system\whoami.exe /groups | $system\findstr.exe /c:`"S-1-16-8192`" > nul || goto wrong"
    "cd /d `"$Directory`""
    "call $quoted >> `"$lab\output.log`" 2>&1"
    'set CODE=%ERRORLEVEL%'
)
$lines += @(
    "echo %CODE% > `"$lab\done`""
    'exit /b'
    ':wrong'
    "echo this is not the local user at medium integrity >> `"$lab\output.log`""
    "echo 90 > `"$lab\done`""
)
Remove-Item "$lab\done", "$lab\output.log" -ErrorAction SilentlyContinue
$file = "$lab\run.cmd"
Set-Content -Encoding ascii $file $lines
if ($PrivateHome) {
    Set-Content -Encoding ascii "$lab\open.cmd" @(
        '@echo off'
        "rmdir /s /q `"$PrivateHome\agents`" 2> nul"
        "rmdir /s /q `"$PrivateHome\clients`" 2> nul"
        "$system\icacls.exe `"$PrivateHome`" /grant `"*S-1-5-32-544:(OI)(CI)RX`" /T /C /Q > nul"
    )
}

$who = [pscredential]::new("$env:COMPUTERNAME\$name", $secret)
$started = Start-Process -FilePath $file -Credential $who -LoadUserProfile -WorkingDirectory $lab -PassThru `
    -RedirectStandardOutput "$lab\pipe.log" -RedirectStandardError "$lab\errors.log"
$ended = $false
try {
    $ended = $started.WaitForExit($Minutes * 60 * 1000)
} finally {
    if (-not $ended) {
        & "$system\taskkill.exe" /T /F /PID $started.Id | Out-Host
    }
    if ($PrivateHome) {
        $opened = Start-Process -FilePath "$lab\open.cmd" -Credential $who -LoadUserProfile -WorkingDirectory $lab `
            -PassThru -RedirectStandardOutput "$lab\open.log" -RedirectStandardError "$lab\open-errors.log"
        if (-not $opened.WaitForExit(5 * 60 * 1000)) {
            Write-Host 'the private home was not opened in time'
        }
    }
    if (Test-Path "$lab\output.log") {
        Get-Content "$lab\output.log"
    }
}
if (-not $ended -or -not (Test-Path "$lab\done")) {
    Get-Content "$lab\pipe.log", "$lab\errors.log" -ErrorAction SilentlyContinue
    Write-Host 'the command did not end at medium integrity'
    exit 1
}
exit [int](Get-Content "$lab\done").Trim()
