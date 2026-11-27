@echo off
setlocal
set "JAVA_HOME=%~dp0tools\jdk"
set "MAVEN_USER_HOME=%~dp0maven"
if not exist "%JAVA_HOME%\bin\java.exe" (
  echo Missing project JDK: "%JAVA_HOME%" 1>&2
  exit /b 1
)
if not exist "%~dp0tools\maven\bin\mvn.cmd" (
  echo Missing project Maven: "%~dp0tools\maven" 1>&2
  exit /b 1
)
"%~dp0tools\maven\bin\mvn.cmd" "-Dmaven.repo.local=%MAVEN_USER_HOME%\repository" %*
