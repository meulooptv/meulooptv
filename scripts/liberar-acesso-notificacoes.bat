@echo off
setlocal
rem Libera o "acesso a notificacoes" do Meu Loop TV (necessario para o motor YouTube oficial)
rem em aparelhos Android TV que nao mostram essa configuracao na interface.
rem Uso: liberar-acesso-notificacoes.bat 192.168.0.50
if "%~1"=="" (
  echo Uso: liberar-acesso-notificacoes.bat IP_DA_TV
  exit /b 1
)
set "ADB=adb"
if exist "%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe" set "ADB=%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe"
"%ADB%" connect %~1:5555
"%ADB%" -s %~1:5555 shell cmd notification allow_listener br.com.meulooptv/br.com.meulooptv.playback.official.MediaListenerService
echo Pronto. Abra o Meu Loop TV ^> Diagnostico ^> Atualizar para conferir.
