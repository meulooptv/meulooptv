# Nuvem e app do celular (versão 0.3)

## Como funciona

```
 iPhone / Android (app web)          Supabase (nuvem)                TV (Meu Loop TV)
 ───────────────────────────        ─────────────────────           ────────────────────
 lista, editor, controle   ──────▶  videos, playlists,   ◀──────    a cada 3 s: tv_poll
 (tempo real)              ◀──────  members, tv_commands ──────▶    (comandos + pareamento)
                                    tv_status (RLS)                 lista a cada 20 s
```

- **Uma lista por família.** Quem inclui, edita, esconde ou exclui um vídeo altera para todos;
  os outros celulares atualizam na hora (Realtime) e a TV em até 20 s (ou na hora, se receber um
  comando).
- **Sequências.** Uma sequência é uma lista ordenada de vídeos já salvos (até 50). Na TV ela
  toca o trecho de cada vídeo, um depois do outro, e volta ao primeiro sem parar. Vídeos
  escondidos ou apagados são pulados. Se algum vídeo da sequência estiver marcado para o player
  incorporado, a sequência inteira usa o incorporado; senão usa o YouTube oficial.
- **Ninguém precisa de conta.** Cada celular e a TV entram com login anônimo do Supabase e viram
  membros da família por código:
  - celular: código de convite da família (10 caracteres), enviado por link;
  - TV: código de 6 números mostrado na tela, digitado num celular da família.
- **Segurança:** todas as tabelas têm RLS. Quem não é membro não lê nem grava nada. O
  administrador pode remover pessoas e trocar o código de convite.

## Endereços

| Item | Valor |
|---|---|
| Projeto Supabase | `vtybpivuyxkpubvdolfw` (organização meulooptv, plano gratuito) |
| URL da API | `https://vtybpivuyxkpubvdolfw.supabase.co` |
| Publishable key | em `cloud.properties` e `cloud/painel/config.js` (pública por natureza) |
| App do celular | `https://meulooptv.github.io/meulooptv/` (branch `gh-pages` do repositório `meulooptv/meulooptv`) |
| Scripts do banco | `cloud/supabase/001_meulooptv.sql` e `002_sequencias.sql`, nesta ordem (podem ser executados de novo sem perder dados) |

Configuração manual exigida no painel do Supabase (já feita): **Authentication → Sign In /
Providers → Allow anonymous sign-ins = ligado**.

## Primeiro uso

1. No iPhone, abra o app do celular no Safari → **Primeiro acesso? Criar a família**.
2. Na TV, abra o Meu Loop TV: aparece um código de 6 números.
3. No celular: **Conectar a TV** → digite o código.
4. **⚙︎ → Enviar convite** para esposa, sogra e babá (WhatsApp). Elas abrem o link e digitam o nome.
5. Cada um instala como app: iPhone (Safari → Compartilhar → Adicionar à Tela de Início);
   Android (Chrome → ⋮ → Instalar app).

## Criar uma sequência (ex.: dois vídeos em loop)

1. No app do celular, na tela inicial: **🔁 Nova sequência**.
2. Dê um nome e toque **＋ Pôr** nos vídeos, na ordem em que devem tocar (↑ ↓ reordenam, ✕ tira).
3. **💾 Salvar e tocar na TV**. A sequência também aparece na grade da TV (com 🔁), para escolher
   pelo controle.

No YouTube oficial o app não sabe o ID do vídeo em reprodução, só o título; por isso, ao trocar de
vídeo, o motor espera o título mudar (até 12 s) antes de vigiar o novo trecho.

## Publicar uma nova versão do app do celular

```bat
cd C:\MeuLoopTV
git add -A && git commit -m "..." && git push origin main
git subtree split --prefix cloud/painel -b gh-pages && git push -f origin gh-pages
```

## Limitações

- A TV só recebe comandos com o app **aberto** (tela da lista ou tocando um vídeo). Se a TV estiver
  em outro app, o comando "Tocar na TV" fica valendo por 2 minutos.
- Para a TV abrir o vídeo pedido pelo celular mesmo com outro app na tela, foi liberada por ADB a
  permissão "sobrepor a outros apps" (`appops set br.com.meulooptv SYSTEM_ALERT_WINDOW allow`).
- A TV grava "visto por último" no máximo 1 vez por minuto e a tabela de membros não está no
  tempo real: antes, isso fazia os celulares redesenharem a tela a cada 3 s ("pisca-pisca").
- O plano gratuito do Supabase pausa projetos sem nenhum acesso por 7 dias; com a TV e os celulares
  usando, isso não acontece.
- Os vídeos tocados pelo "player do app" (não o YouTube oficial) não usam a conta Premium.
