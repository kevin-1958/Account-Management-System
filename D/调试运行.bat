@echo off
chcp 936 >nul
cd /d "%~dp0"
echo Starting console mode, close this window to stop the server.
echo.
"%~dp0TanboServerConsole.exe" -open
pause
