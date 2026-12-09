@echo off
chcp 65001 >nul
title Meu Loop TV - instalar na LG da sala
cd /d C:\MeuLoopTV
echo ==================================================================
echo  Meu Loop TV - instalar na TV LG da sala (192.168.0.170)
echo ==================================================================
echo.
echo  Na TV, no app Developer Mode, confira que "Key Server" esta LIGADO.
echo  Depois digite aqui o Passphrase que aparece na TV e aperte Enter.
echo.
call ares-setup-device -r lg-sala >nul 2>nul
call ares-setup-device -a lg-sala -i "host=192.168.0.170" -i "port=9922" -i "username=prisoner" >nul || goto erro
echo Digite o Passphrase da TV:
call ares-novacom --device lg-sala --getkey || goto erro
echo.
echo Instalando...
if exist saida\lg rmdir /s /q saida\lg
call ares-package webos -o saida\lg -n >nul || goto erro
for %%f in (saida\lg\*.ipk) do call ares-install --device lg-sala "%%f" || goto erro
call ares-launch --device lg-sala br.com.meulooptv.tv
echo.
echo PRONTO! O Meu Loop TV abriu na TV da sala. Pode fechar esta janela.
pause
exit /b 0
:erro
echo.
echo *** Nao deu certo. Confira o Key Server ligado na TV e tente de novo
echo *** (feche esta janela e de dois cliques em scripts\lg-sala.bat).
pause
exit /b 1
