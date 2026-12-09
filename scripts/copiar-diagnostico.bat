@echo off
rem Copia o relatorio de diagnostico gerado na TV para a pasta "saida".
rem Uso: copiar-diagnostico.bat 192.168.0.50
if "%~1"=="" (
  echo Uso: copiar-diagnostico.bat IP_DA_TV
  exit /b 1
)
cd /d "%~dp0.."
set "ADB=adb"
if exist "%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe" set "ADB=%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe"
if not exist saida mkdir saida
"%ADB%" connect %~1:5555
"%ADB%" -s %~1:5555 pull /sdcard/Android/data/br.com.meulooptv/files/diagnostico.txt saida\diagnostico.txt
