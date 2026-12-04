# TV-Kit SHOT: a screenshot of whatever the TV shows right now, saved as shots\tv-now.png and shots\tv-now.jpg.
# It only looks: nothing on the TV is changed. Needs the same debugging setting as TV-KIT.bat.

. (Join-Path $PSScriptRoot 'common.ps1')
Start-Log 'tvshot'

Write-Host ''
Write-Host 'TV-Kit  SHOT: a screenshot of the TV right now' -ForegroundColor White

try {
    Step 'adb'
    if (-not (Initialize-Adb)) { exit 1 }

    Step 'Find and connect to the TV'
    $script:Serial = Connect-Tv
    if (-not $script:Serial) { Bad 'No TV connected. Is debugging on in the TV''s Developer options?'; exit 1 }

    Step 'Screenshot'
    Get-TvShot 'tv-now'
    $jpg = Join-Path $script:ShotsDir 'tv-now.jpg'
    if (Test-Path -LiteralPath $jpg) {
        Say 'Done: shots\tv-now.jpg. Tell Claude it''s ready, or attach it in the chat.' 'Green'
        try { Start-Process -FilePath 'explorer.exe' -ArgumentList ('/select,"' + $jpg + '"') } catch { }
    }
} catch {
    Bad ('Something went wrong: ' + $_)
    Say ('Every command is in the log: ' + $script:LogFile)
    exit 1
}
