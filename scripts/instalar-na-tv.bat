@echo off
setlocal
rem Uso: instalar-na-tv.bat 192.168.0.50   (IP da Mi Box S)
cd /d "%~dp0.."
if "%~1"=="" (
  echo Uso: instalar-na-tv.bat IP_DA_TV
  echo Veja o IP em Configuracoes ^> Rede e Internet na Mi Box S.
  exit /b 1
)
set "ADB=adb"
if exist "%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe" set "ADB=%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe"
set "APK=saida\MeuLoopTV-poc-debug.apk"
if not exist "%APK%" set "APK=app\build\outputs\apk\debug\app-debug.apk"
if not exist "%APK%" (
  echo APK nao encontrado. Rode scripts\compilar.bat primeiro.
  exit /b 1
)
"%ADB%" connect %~1:5555
echo Se a TV perguntar "Permitir depuracao?", confirme com o controle e rode este script de novo.
"%ADB%" -s %~1:5555 install -r "%APK%"
