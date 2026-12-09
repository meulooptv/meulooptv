# Meu Loop TV — versão 0.1 (prova de conceito)

Aplicativo para Android TV (alvo: Xiaomi Mi Box S) que repete um trecho de vídeo do YouTube
em loop infinito: ao chegar ao **tempo final**, volta sozinho ao **tempo inicial**, sem ninguém
mexer no controle. Feito para uma criança autista que gosta de rever a mesma cena.

> **Situação desta entrega:** é a **Etapa 1 — prova de conceito**. O APK de debug foi compilado em
> 08/12/2026 no Windows (`gradlew.bat assembleDebug`, BUILD SUCCESSFUL) e os 36 testes automáticos
> passaram (`gradlew.bat testDebugUnitTest`). A compatibilidade com a TV Box e com o YouTube
> Premium **foi validada em 08/12/2026 no Xiaomi TV Box S 2ª geração (Android TV 14)**: os dois
> motores repetiram o trecho na TV — veja [docs/05_RELATORIO_DE_TESTES.md](docs/05_RELATORIO_DE_TESTES.md).

## O que a prova de conceito faz

| Item da Etapa 1 | Onde está |
|---|---|
| Campo de link, tempo inicial e tempo final | Tela inicial (`ui/MainActivity`) |
| Botões Iniciar loop / Parar loop | Tela inicial |
| Tela de diagnóstico | `ui/DiagnosticsActivity` + `diagnostics/` |
| Teste de integração com o YouTube oficial | Diagnóstico → "Teste ativo do YouTube oficial" (`diagnostics/OfficialActiveTest`) |
| Player incorporado como alternativa | `playback/embedded/` (YouTube IFrame Player API em WebView) |
| Motor de loop A-B independente da interface | `loop/LoopStateMachine` + `loop/LoopEngine` |

Modos já suportados pelo motor: loop infinito do trecho (padrão), loop do vídeo completo,
repetição por quantidade, reprodução única e sequência de trechos (esta última aparece na
interface só na Etapa 3, junto com a biblioteca).

## Os dois motores de reprodução

1. **Player incorporado (recomendado para começar).** A página oficial da IFrame Player API roda
   num WebView, identificada com o Referer `https://br.com.meulooptv`, como o YouTube exige. Lê
   a posição com `getCurrentTime()` e volta com `seekTo()`. **Limitação:** não usa a conta do
   aparelho, então **não aproveita o YouTube Premium** e pode exibir anúncios. Vídeos cujo dono
   proíbe incorporação (erros 101/150) não tocam neste modo.
2. **YouTube oficial (experimental).** Abre o vídeo no app oficial (com a conta Premium) e
   controla a reprodução pela sessão de mídia do Android (`MediaSessionManager` →
   `MediaController.TransportControls.seekTo`). Exige liberar o **acesso a notificações** do
   Meu Loop TV. Se o app do YouTube aceita esses comandos na Mi Box S, só o diagnóstico no
   aparelho vai dizer.

## Estrutura

```
MeuLoopTV/
├─ app/src/main/java/br/com/meulooptv/
│  ├─ core/          tempo (2:35 ↔ ms), links do YouTube, log
│  ├─ domain/        trecho, plano, modos, validação
│  ├─ loop/          motor A-B (máquina de estados pura + executor com coroutines)
│  ├─ playback/      interface comum PlaybackEngine
│  │  ├─ embedded/   IFrame API em WebView
│  │  └─ official/   MediaSession, serviço em primeiro plano, acesso a notificações
│  ├─ diagnostics/   verificações do aparelho e teste ativo
│  ├─ network/       monitor de conexão
│  └─ ui/            telas da PoC (formulário, player, diagnóstico)
├─ app/src/main/assets/player.html   página do player incorporado
├─ app/src/test/                     testes automáticos (simulador de player)
├─ scripts/                          .bat para compilar, testar e instalar
└─ docs/                             manuais, arquitetura, testes
```

## Documentação

- [Instalação na Xiaomi Mi Box S](docs/01_INSTALACAO_MI_BOX_S.md)
- [Manual de uso](docs/02_MANUAL_DE_USO.md)
- [Arquitetura](docs/03_ARQUITETURA.md)
- [Compilação no Windows](docs/04_COMPILACAO_WINDOWS.md)
- [Relatório de testes e limitações conhecidas](docs/05_RELATORIO_DE_TESTES.md)

## Compilação rápida

```bat
scripts\compilar.bat
```
ou, com o ambiente já configurado: `gradlew.bat assembleDebug`. O APK sai em
`app\build\outputs\apk\debug\app-debug.apk`.

## Versões

Kotlin 2.0.21 · Android Gradle Plugin 8.7.3 · Gradle 8.11.1 (wrapper incluído) ·
compileSdk 35 · targetSdk 34 · minSdk 23 · JDK 17+.

## Próximas etapas

2. Motor de reprodução: ajustes finos após o diagnóstico na TV (latência real do `seekTo`).
3. Biblioteca: Room, favoritos, categorias, vários trechos por vídeo, exportar/importar JSON.
4. Interface definitiva em Compose for TV e modo infantil com PIN.
5. Painel pelo celular (servidor HTTP local + QR Code + pareamento por PIN).
6. Testes de estabilidade no aparelho (1 h, 8 h, Wi-Fi, reinício).
