@echo off
title TV-Kit - screenshot of the TV
cd /d "%~dp0"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0tools\tvshot.ps1"
echo.
pause
