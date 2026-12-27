# Installs a new Tunely once the old one has ended, and opens it. Installer.kt starts it.
$old = Get-Process -Id $env:TUNELY_PID -ErrorAction SilentlyContinue
# Closing the connections takes a moment.
if ($old -and -not $old.WaitForExit(60000)) {
    Set-Content -LiteralPath $env:TUNELY_FAILED 'Tunely did not end. Quit it and try again.'
    exit 1
}
try {
    $p = Start-Process msiexec.exe -Verb RunAs -Wait -PassThru -ArgumentList '/i', ('"' + $env:TUNELY_NEW + '"'), '/passive', '/norestart'
    # 3010: installed, but Windows wants to start again some time.
    if ($p.ExitCode -notin 0, 3010) { Set-Content -LiteralPath $env:TUNELY_FAILED "Windows' installer ended with $($p.ExitCode)." }
} catch {
    Set-Content -LiteralPath $env:TUNELY_FAILED 'Windows asked for your permission, and did not get it.'
}
Start-Process -FilePath $env:TUNELY_PROGRAM
