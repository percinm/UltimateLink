@echo off
REM Cift tikla: UltimateLink.exe uretir (ayrinti icin make-windows-app.ps1).
powershell -ExecutionPolicy Bypass -File "%~dp0make-windows-app.ps1" %*
pause
