# Nuvem e app do celular (versão 0.2)

## Como funciona

```
 iPhone / Android (app web)          Supabase (nuvem)                TV (Meu Loop TV)
 ───────────────────────────        ─────────────────────           ────────────────────
 lista, editor, controle   ──────▶  videos, members,     ◀──────    a cada 3 s: tv_poll
 (tempo real)              ◀──────  tv_commands,         ──────▶    (comandos + pareamento)
                                    tv_status (RLS)                 lista a cada 20 s
```

- **Uma lista por família.** Quem inclui, edita, esconde ou exclui um vídeo altera para todos;
  os outros celulares atualizam na hora (Realtime) e a TV em até 20 s (ou na hora, se receber um
  comando).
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
| Script do banco | `cloud/supabase/001_meulooptv.sql` (pode ser executado de novo sem perder dados) |

Configuração manual exigida no painel do Supabase (já feita): **Authentication → Sign In /
Providers → Allow anonymous sign-ins = ligado**.

## Primeiro uso

1. No iPhone, abra o app do celular no Safari → **Primeiro acesso? Criar a família**.
2. Na TV, abra o Meu Loop TV: aparece um código de 6 números.
3. No celular: **Conectar a TV** → digite o código.
4. **⚙︎ → Enviar convite** para esposa, sogra e babá (WhatsApp). Elas abrem o link e digitam o nome.
5. Cada um instala como app: iPhone (Safari → Compartilhar → Adicionar à Tela de Início);
   Android (Chrome → ⋮ → Instalar app).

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
- O plano gratuito do Supabase pausa projetos sem nenhum acesso por 7 dias; com a TV e os celulares
  usando, isso não acontece.
- Os vídeos tocados pelo "player do app" (não o YouTube oficial) não usam a conta Premium.
