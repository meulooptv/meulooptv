@echo off
setlocal
rem ==================================================================
rem  Meu Loop TV - compila o APK de debug (gradlew.bat assembleDebug)
rem ==================================================================
cd /d "%~dp0.."

if defined JAVA_HOME goto java_ok
if exist "%LOCALAPPDATA%\Android\jdk17\bin\java.exe" set "JAVA_HOME=%LOCALAPPDATA%\Android\jdk17"
if defined JAVA_HOME goto java_ok
if exist "%ProgramFiles%\Android\Android Studio\jbr\bin\java.exe" set "JAVA_HOME=%ProgramFiles%\Android\Android Studio\jbr"
if defined JAVA_HOME goto java_ok
echo [ERRO] Java nao encontrado. Instale o Android Studio ou defina JAVA_HOME (JDK 17 ou mais novo).
goto erro
:java_ok
echo Java: %JAVA_HOME%

if exist local.properties goto sdk_ok
if not exist "%LOCALAPPDATA%\Android\Sdk" goto sem_sdk
>local.properties echo sdk.dir=%LOCALAPPDATA:\=\\%\\Android\\Sdk
echo Criado local.properties apontando para %LOCALAPPDATA%\Android\Sdk
goto sdk_ok
:sem_sdk
echo [ERRO] Android SDK nao encontrado em %LOCALAPPDATA%\Android\Sdk.
echo Abra o Android Studio uma vez (ele instala o SDK) ou crie local.properties (veja local.properties.example).
goto erro
:sdk_ok

call gradlew.bat assembleDebug
if errorlevel 1 goto erro

if not exist saida mkdir saida
copy /y "app\build\outputs\apk\debug\app-debug.apk" "saida\MeuLoopTV-poc-debug.apk" >nul
echo.
echo APK gerado:
echo   app\build\outputs\apk\debug\app-debug.apk
echo   saida\MeuLoopTV-poc-debug.apk (copia)
exit /b 0

:erro
echo.
echo A compilacao nao foi concluida. Veja as mensagens acima.
exit /b 1
