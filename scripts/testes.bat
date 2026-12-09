@echo off
rem Executa os testes automaticos do motor de loop (nao precisam da TV).
cd /d "%~dp0.."
if not defined JAVA_HOME if exist "%LOCALAPPDATA%\Android\jdk17\bin\java.exe" set "JAVA_HOME=%LOCALAPPDATA%\Android\jdk17"
if not defined JAVA_HOME if exist "%ProgramFiles%\Android\Android Studio\jbr\bin\java.exe" set "JAVA_HOME=%ProgramFiles%\Android\Android Studio\jbr"
call gradlew.bat testDebugUnitTest
echo Relatorio: app\build\reports\tests\testDebugUnitTest\index.html
