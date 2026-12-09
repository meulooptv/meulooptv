# Manual de uso — prova de conceito

## Controle remoto

| Tecla | Na tela inicial | No player |
|---|---|---|
| Setas | Move a seleção (contorno branco) | Mostra a barra de controles do loop |
| OK | Escolhe / abre o teclado | Pausa ou continua |
| Voltar | Sai do app | Esconde a barra; com a barra escondida, volta à tela inicial |
| Play/Pause (se houver) | — | Pausa ou continua |

## Repetir uma cena

1. Em **Link do YouTube**, cole ou digite o link (aceita `youtube.com/watch?v=…`, `youtu.be/…`,
   `shorts/…` ou só o ID de 11 caracteres). Pelo celular fica mais fácil: na Etapa 5 o painel
   web vai permitir colar o link direto do telefone.
2. **Tempo inicial** e **Tempo final**: aceita `2:35`, `02:35`, `155`, `2m35s` ou `1:02:35`.
   Deixe o tempo final vazio para ir até o fim do vídeo. Se o link tiver `?t=155`, o tempo
   inicial vazio usa esse valor.
3. **Modo** (cada OK troca):
   - Loop infinito do trecho — padrão;
   - Loop infinito do vídeo completo;
   - Repetir uma quantidade de vezes — aparece o campo de quantidade;
   - Reprodução única do trecho.
4. **Motor**: player incorporado ou YouTube oficial (veja abaixo).
5. **Iniciar loop**.

Exemplo do enunciado: início `2:35`, fim `3:12`. Ao chegar em 3:12 o vídeo volta para 2:35 e
continua, sem parar, até alguém pausar ou sair.

## Barra de controles do player incorporado

Aparece embaixo do vídeo, sem cobrir a imagem, e some sozinha depois de 6 segundos:

- **Pausar / Continuar**
- **Reiniciar trecho** — volta ao tempo inicial
- **Loop: ligado / desligado** — desligado, o vídeo segue normalmente
- **Alterar trecho** — volta à tela inicial com os valores preenchidos
- **Voltar**

A linha de status mostra a situação, quantas voltas já foram feitas e a posição atual.

## Qual motor usar

| | Player incorporado | YouTube oficial (experimental) |
|---|---|---|
| Conta Premium do aparelho | **Não** — pode ter anúncios | Sim |
| Permissão especial | Nenhuma | Acesso a notificações |
| Vídeos que proíbem incorporação | Não tocam (erro 101/150) | Tocam |
| Precisão do retorno | Boa: o app lê a posição diretamente | Depende do app do YouTube aceitar `seekTo` |
| Barra de controles do loop | Sim | Não: usa os controles do YouTube; parar pelo Meu Loop TV |

No motor oficial, o app abre o YouTube e um serviço em segundo plano faz o loop. Para encerrar,
volte ao Meu Loop TV e use **Parar loop**. Se você trocar de vídeo no próprio YouTube, o loop é
suspenso automaticamente (o app não "briga" com a escolha). Fechar o YouTube encerra o loop em
até 2 minutos.

## Situações e mensagens

- **"Pausado"** — alguém pausou (no app ou no controle). O loop respeita e não retoma sozinho.
- **"Conexão lenta…"** — o vídeo está carregando; esse tempo não conta como reprodução.
- **"Sem conexão com a internet"** — quando o Wi-Fi volta, o vídeo é recarregado na posição em que
  estava.
- **"O dono do vídeo não permite reprodução fora do YouTube…"** — use o motor YouTube oficial.
- **"O player não respondeu ao comando de posicionamento"** — o motor desiste depois de 3
  tentativas em vez de ficar repetindo; use "Reiniciar trecho" ou outro motor.

## Diagnóstico

Mostra, item por item, o que funciona no aparelho: modelo, Android, arquitetura, tela, memória,
rede, apps do YouTube, acesso a notificações, sessões de mídia, comandos aceitos, WebView e os
resultados dos testes. Cada item vem marcado como OK, ATENÇÃO, FALHA ou INFO.
