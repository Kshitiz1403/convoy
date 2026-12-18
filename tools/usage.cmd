@echo off
rem Who uses what in Convoy: tools\usage.cmd [days, 30 if left out]. See tools\usage.js.
setlocal
set "NODE=%USERPROFILE%\android-dev\node24\node.exe"
if not exist "%NODE%" set "NODE=node"
"%NODE%" "%~dp0usage.js" %*
