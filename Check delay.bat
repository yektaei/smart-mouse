@echo off
cd /d "%~dp0"
where pyw >nul 2>nul && (start "" pyw -3 "%~dp0delay_test.py" & exit /b)
where pythonw >nul 2>nul && (start "" pythonw "%~dp0delay_test.py" & exit /b)
echo The delay test needs Python 3.10 or newer, from https://www.python.org/downloads/
pause
