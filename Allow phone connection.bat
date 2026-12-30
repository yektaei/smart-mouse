@echo off
rem Run once. Lets devices on the SAME network reach Smart-Mouse, and only Smart-Mouse's port (8765).
rem Undo: delete the rule "Smart-Mouse" in Windows Defender Firewall, Inbound Rules.
set "SELF=%~f0"
set "PYW="
for /f "delims=" %%p in ('py -3 -c "import sys,os;print(os.path.join(sys.base_prefix,'pythonw.exe'))"') do set "PYW=%%p"
if not defined PYW goto nopython
if "%1"=="check" goto check
net session >nul 2>nul
if errorlevel 1 goto elevate
netsh advfirewall firewall delete rule name="Smart-Mouse" >nul
netsh advfirewall firewall delete rule name="PhonePen" >nul
netsh advfirewall firewall add rule name="Smart-Mouse" dir=in action=allow protocol=TCP localport=8765 remoteip=localsubnet profile=any program="%PYW%"
powershell -NoProfile -Command "$b = Get-NetFirewallApplicationFilter -Program $env:PYW -ErrorAction SilentlyContinue | Get-NetFirewallRule | Where-Object { $_.Action -eq 'Block' -and $_.Direction -eq 'Inbound' -and $_.Enabled -eq 'True' }; if ($b) { Write-Host 'NOTE: Windows also has a rule that BLOCKS Python, and it wins. Delete it in Windows Defender Firewall, Inbound Rules:' $b.DisplayName }"
pause
exit /b
:elevate
powershell -NoProfile -Command "Start-Process -Verb RunAs -FilePath $env:SELF"
exit /b
:nopython
echo Smart-Mouse needs Python 3.10 or newer, from https://www.python.org/downloads/
pause
exit /b
:check
echo %SELF%
echo %PYW%
powershell -NoProfile -Command "Test-Path -LiteralPath $env:SELF, $env:PYW"
