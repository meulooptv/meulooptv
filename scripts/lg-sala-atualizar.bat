@echo off
chcp 65001 >nul
title Meu Loop TV - atualizar o app na LG da sala
cd /d C:\MeuLoopTV
echo Atualizando o Meu Loop TV na TV LG da sala...
if exist saida\lg rmdir /s /q saida\lg
call ares-package webos -o saida\lg -n >nul || goto erro
for %%f in (saida\lg\*.ipk) do call ares-install --device lg-sala "%%f" || goto erro
call ares-launch --device lg-sala br.com.meulooptv.tv
echo.
echo PRONTO! Pode fechar esta janela.
pause
exit /b 0
:erro
echo.
echo *** Nao deu certo. A TV precisa estar ligada, com o Developer Mode ativo.
pause
exit /b 1
