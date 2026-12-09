# Arquitetura

## Visão geral

```
           ┌──────────────── ui ─────────────────┐
           │ MainActivity  PlayerActivity  Diag. │
           └───────┬──────────────┬──────────────┘
                   │ LoopPlan     │ StateFlow<LoopState>
             ┌─────▼──────────────┴─────┐
             │ loop.LoopEngine          │  coroutines + Mutex (um ciclo por vez)
             │   └ LoopStateMachine     │  lógica pura, testável, sem Android
             └─────┬────────────────────┘
                   │ interface playback.PlaybackEngine
        ┌──────────┴───────────┐
┌───────▼────────────┐  ┌──────▼─────────────────────┐
│ embedded           │  │ official                   │
│ EmbeddedYouTube-   │  │ OfficialYouTubeEngine      │
│ Engine (WebView +  │  │ (MediaSessionManager,      │
│ IFrame Player API) │  │  MediaController)          │
└────────────────────┘  │ LoopForegroundService      │
                        │ MediaListenerService       │
                        └────────────────────────────┘
```

## Pacotes

| Pacote | Responsabilidade | Android? |
|---|---|---|
| `core` | Conversão de tempo, links do YouTube, log | Só `AppLog` |
| `domain` | `LoopSegment`, `LoopPlan`, `LoopMode`, `SegmentValidator` | Não |
| `playback` | Interface `PlaybackEngine`, `PlayerSnapshot`, `PlayerStatus` | Não |
| `playback.embedded` | IFrame API em WebView, mapeamento dos códigos de erro | Sim |
| `playback.official` | Sessão de mídia do YouTube oficial, serviço em primeiro plano, acesso a notificações, deep link | Sim |
| `loop` | Motor A-B | Não |
| `diagnostics` | Verificações do aparelho, teste ativo, armazenamento de resultados | Sim |
| `network` | Monitor de conectividade | Sim |
| `ui` | Telas da PoC | Sim |

Pacotes previstos para as próximas etapas: `data`, `database` (Room), `remote` (painel web),
`security` (PIN/token), `ui.home`, `ui.editor`, `ui.settings`, `ui.kids`. Eles não foram criados
vazios de propósito: entram junto com o código que os justifica.

## Motor de loop

### Por que uma máquina de estados pura
`LoopStateMachine.step(snapshot, agora)` recebe uma fotografia do player e devolve **ações**
(`Seek`, `Play`, `Pause`, `Load`) e **quando olhar de novo**. Sem threads e sem relógio próprio,
dá para simular 8 horas de reprodução em milissegundos e testar casos difíceis (seek ignorado,
erro, queda de rede) de forma determinística.

### Ciclo
1. Lê o player (`snapshot`).
2. Erro → recupera com espera crescente (2 s, 4 s, 8 s… até 30 s; no máximo 5 vezes) ou para,
   se o erro for permanente (vídeo removido, incorporação proibida).
3. Carregamento pendente → aguarda até 20 s, com até 3 tentativas.
4. Vídeo diferente na tela → suspende o loop (não briga com o usuário).
5. Seek pendente → **não envia outro** até confirmar a chegada ou expirar (4 s, até 3 tentativas).
   Essa regra elimina seeks duplicados.
6. Pausado → registra como pausa do usuário e não retoma sozinho.
7. Buffering → espera; não conta como reprodução. Aviso depois de 15 s, recarga depois de 45 s.
8. Reproduzindo:
   - antes do início do trecho → entra no trecho;
   - em `fim − 40 ms` ou depois → volta ao início (`seekTo`);
   - senão, agenda a próxima leitura.

### Intervalo de monitoramento
- 250 ms normalmente;
- 100 ms a menos de 750 ms do fim;
- a última leitura é agendada para o instante do fim (mínimo 10 ms), o que reduz o atraso.

`endSeconds` da IFrame API não é usado: depois de um `seekTo` ele deixa de valer, então o limite
final é sempre controlado pelo motor.

### Concorrência e memória
- `LoopEngine` executa leitura, decisão e comandos dentro do mesmo `Mutex`: um comando do usuário
  (pausar, reiniciar) nunca se intercala com um ciclo pela metade.
- O motor vive no escopo de quem o criou (`lifecycleScope` da Activity ou do Service) e morre com
  ele. O WebView é destruído explicitamente em `onDestroy`.
- A máquina de estados não acumula listas: o uso de memória é constante, horas a fio.

### Proteções contra ciclos infinitos de erro
- Seek sem efeito: 3 tentativas e depois falha com mensagem; também detecta "voltas rápidas
  demais" (seek que parece funcionar mas não funciona).
- Pedidos de play automáticos: no máximo 5 e um a cada 3 s.
- Recuperações: no máximo 5, com espera crescente; o contador zera após 60 s de reprodução estável.

## Player incorporado

- `assets/player.html` carrega `https://www.youtube.com/iframe_api` e cria o `YT.Player`.
- Carregado com `loadDataWithBaseURL("https://br.com.meulooptv/", …)`: é assim que o Android WebView
  envia o Referer exigido pelo YouTube (formato `https://<id do app>`). `origin` e
  `widget_referrer` recebem o mesmo valor. Sem isso o YouTube devolve o erro 153.
- Ponte nos dois sentidos: o Kotlin chama `loopBridge.snapshot()/seek()/play()/pause()/load()` via
  `evaluateJavascript` (com timeout de 1,5 s); o JavaScript avisa eventos via
  `AndroidBridge.onEvent`.
- Regras do YouTube respeitadas: controles do player visíveis (`controls=1`), nada sobre o vídeo (a
  barra do app fica abaixo e reduz a área do player), nenhuma alteração visual do player.
- Navegação para fora da página bloqueada; se o processo do WebView morrer, a tela é recriada.

## YouTube oficial

- Abertura: `Intent.ACTION_VIEW` com `https://www.youtube.com/watch?v=ID&t=Ns` direcionado ao pacote
  `com.google.android.youtube.tv` (ou outro instalado).
- Controle: `MediaSessionManager.getActiveSessions(componente)` exige a permissão de sistema
  `MEDIA_CONTENT_CONTROL` **ou** um `NotificationListenerService` liberado pelo usuário — por isso
  existe o `MediaListenerService`.
- Posição: `PlaybackState.position` + tempo desde `lastPositionUpdateTime` × velocidade.
- Identificação: o app oficial não expõe o ID do vídeo de forma documentada; o motor usa o
  **título** da sessão para perceber troca de vídeo.
- `LoopForegroundService` mantém o motor vivo com o YouTube em primeiro plano (tipo `specialUse` no
  Android 14+). Encerra sozinho 2 min depois de a sessão desaparecer.

## Decisões da Etapa 1

| Decisão | Motivo |
|---|---|
| Interface da PoC com Views clássicas, não Compose | Campos de texto e foco por D-pad no `EditText` são bem testados em TV; menos dependências para a PoC. A interface definitiva (Etapa 4) será em Compose for TV, reaproveitando `loop`, `playback` e `domain` sem alterações. |
| Sem Room nesta etapa | O enunciado pede para não avançar a funcionalidades secundárias antes da PoC. Os últimos valores ficam em SharedPreferences. |
| `leanback` com `required="false"` | Permite instalar também em celular/emulador para testar. |
| Versões das dependências fixas (fim de 2024) | Conjunto estável e coerente (AGP 8.7.3 + Kotlin 2.0.21 + Gradle 8.11.1). |
