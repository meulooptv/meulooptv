@echo off
chcp 65001 >nul
setlocal
rem ======================================================================
rem  Meu Loop TV - instala o app numa TV LG (webOS) com o Developer Mode.
rem  Uso:  lg-instalar.bat NOME IP      ex.: lg-instalar.bat lg-sala 192.168.0.120
rem  Antes: na TV, app "Developer Mode" com "Dev Mode Status" e "Key Server" ligados.
rem ======================================================================
set "RAIZ=%~dp0.."
set "NOME=%~1"
set "IP=%~2"
if "%NOME%"=="" set /p NOME=Nome para esta TV (ex.: lg-sala):
if "%IP%"=="" set /p IP=IP da TV (aparece no app Developer Mode):

where ares-install >nul 2>nul
if errorlevel 1 (
  echo Instalando as ferramentas da LG ^(webOS CLI^)...
  call npm install -g @webos-tools/cli || goto erro
)

echo.
echo [1/4] Empacotando o app...
if exist "%RAIZ%\saida\lg" rmdir /s /q "%RAIZ%\saida\lg"
call ares-package "%RAIZ%\webos" -o "%RAIZ%\saida\lg" -n || goto erro

echo.
echo [2/4] Cadastrando a TV %NOME% (%IP%)...
call ares-setup-device -r %NOME% >nul 2>nul
call ares-setup-device -a %NOME% -i "host=%IP%" -i "port=9922" -i "username=prisoner" || goto erro

echo.
echo [3/4] Pegando a chave da TV.
echo      Digite o PASSPHRASE que aparece no app Developer Mode da TV (6 letras/numeros):
call ares-novacom --device %NOME% --getkey || goto erro

echo.
echo [4/4] Instalando e abrindo...
for %%f in ("%RAIZ%\saida\lg\*.ipk") do call ares-install --device %NOME% "%%~f" || goto erro
call ares-launch --device %NOME% br.com.meulooptv.tv

echo.
echo Pronto! O Meu Loop TV esta instalado na TV %NOME%.
echo Na TV aparece um codigo de 6 numeros: no celular, Ajustes - Conectar outra TV.
pause
exit /b 0

:erro
echo.
echo *** Algo deu errado. Confira se o Developer Mode esta com "Dev Mode Status" e
echo *** "Key Server" ligados e se a TV esta na mesma rede do PC.
pause
exit /b 1
