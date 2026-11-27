@echo off
setlocal
chcp 65001 >nul
where py.exe >nul 2>nul
if errorlevel 1 goto use_python
py -3 -X utf8 "%~dp0check-progress.py"
goto result
:use_python
python -X utf8 "%~dp0check-progress.py"
:result
set "check_exit=%errorlevel%"
if /i "%~1"=="--no-open" exit /b %check_exit%
if "%check_exit%"=="0" start "" "%~dp0index.html"
if not "%check_exit%"=="0" echo 请检查以上提示和页内待处理问题，修复后重新运行。
if "%check_exit%"=="1" start "" "%~dp0index.html"
if not "%check_exit%"=="0" pause
exit /b %check_exit%
