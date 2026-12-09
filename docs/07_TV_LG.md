# TVs LG (webOS) e várias TVs

## Como é

- O app da LG é um **lançador** (`webos/`, pacote `br.com.meulooptv.tv`) que abre a versão TV hospedada
  em `https://meulooptv.github.io/meulooptv/tv/` (código em `cloud/painel/tv/`). Atualizar o site
  atualiza todas as LGs, sem reinstalar.
- A versão TV faz o mesmo que o app Android da TV: código de 6 números para entrar na família, grade de
  vídeos e sequências, comandos do celular, status e loop. Toca pelo **player incorporado** do
  YouTube (IFrame API); o motor é uma versão simplificada do `LoopStateMachine`.
- Escrita em ES5 para funcionar em navegadores antigos de TV. Também abre em qualquer navegador de TV
  pelo endereço acima.
- Teste sem nuvem: `tv/?demo=VIDEOID,inicio_s,fim_s;VIDEOID,inicio_s,fim_s&mute=1`.

### Controle remoto

| Tela | Tecla | Ação |
|---|---|---|
| Lista | setas, OK | escolher e tocar |
| Player | OK / ⏯ | pausar e continuar |
| Player | ◀ ▶ | vídeo anterior/próximo da sequência |
| Player | Voltar | parar e voltar à lista |

## Instalar numa LG

1. Conta grátis em `webostv.developer.lge.com`.
2. Na TV: LG Content Store → **Developer Mode** → entrar com a conta → **Dev Mode Status** ligado (a TV
   reinicia) → **Key Server** ligado.
3. No PC: `scripts\lg-instalar.bat lg-sala 192.168.0.X` e digitar o *passphrase* que a TV mostra.
4. Na TV aparece o código: no celular, ⚙︎ → **Conectar outra TV**.

O modo desenvolvedor da LG expira em 50 horas sem renovação; o app some da TV quando expira.

## Várias TVs

- Cada TV entra na família com seu próprio código e nome.
- No celular, com mais de uma TV, aparece **Tocar em:** com as TVs e "Todas"; a escolha fica guardada
  no celular. Pausar/Parar de cada cartão de TV continuam indo só para aquela TV.

## Limitações

- O player incorporado não usa o YouTube Premium da conta: podem aparecer anúncios, e vídeos cujo dono
  proíbe incorporação (erros 101/150) não tocam (numa sequência, são pulados).
- Como no Android, a TV só obedece o celular com o app aberto.
- PlayStation não instala apps próprios: use o app na própria TV LG (trocar a entrada).
