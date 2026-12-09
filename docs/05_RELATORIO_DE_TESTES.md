# Relatório de testes e limitações conhecidas

Data: 08/12/2026 · Versão 0.1.0-poc

## 1. Testes executados automaticamente

Executados no ambiente de desenvolvimento (Linux, JDK 21, Kotlin 2.0.21), compilando os pacotes
sem dependência do Android (`core`, `domain`, `playback/PlaybackEngine.kt`, `loop`) e os testes de
`app/src/test`. O player do YouTube foi substituído por um **simulador** (`SimulatedPlayer`) com
relógio virtual que imita latência de seek, buffering, fim de vídeo, pausa, erros e queda de rede.

**Resultado: 36 de 36 testes passaram** (38 de 38 depois da correção feita no aparelho; ver seção 3).

| Teste | O que comprova |
|---|---|
| `cem_repeticoes_consecutivas` | 100 voltas no trecho 02:35–03:12 partindo do início do vídeo; exatamente 1 seek por volta (+1 para entrar no trecho); atraso máximo do retorno < latência do seek + 150 ms |
| `oito_horas_simuladas_com_travamentos` | 8 h de reprodução com quedas de banda de 3 s a cada 20 min: ≥ 95 % das voltas esperadas, nenhuma recarga desnecessária, nenhum seek extra |
| `nao_envia_seek_duplicado_enquanto_aguarda_confirmacao` | Com seek lento (3 s), só 1 comando é enviado |
| `respeita_pausa_feita_pelo_controle_remoto` | Pausa externa respeitada por 10 min, sem "play" automático; retomada continua o loop |
| `pausar_e_continuar_pelo_aplicativo` | Pausar/continuar pelos botões do app |
| `buffering_nao_conta_como_reproducao` | 20 s de buffering não geram volta nem seek; a volta acontece depois do tempo real de reprodução |
| `seek_nao_suportado_nao_entra_em_ciclo_infinito` | Player que ignora seek: no máximo 3 tentativas e falha com mensagem |
| `erro_permanente_para_sem_repetir` | Erro 150 (incorporação proibida): para sem recarregar |
| `erro_temporario_tem_limite_de_tentativas` | Erro persistente: exatamente 5 recargas e para |
| `erro_temporario_se_recupera` | Erro passageiro: 1 recarga e o loop continua |
| `desconexao_e_reconexao` | Player indisponível por 60 s → "desconectado" → volta sozinho |
| `rede_restaurada_recarrega_o_video` | Wi-Fi volta → recarga única → loop continua |
| `loop_do_video_completo` | Vídeo de 60 s em 3 min = 3 voltas |
| `repeticao_por_quantidade` | 3 repetições e pausa |
| `reproducao_unica` | 1 vez, sem seek |
| `sequencia_troca_de_video` | Sequência de 2 trechos em vídeos diferentes alterna os vídeos |
| `inicio_depois_do_fim_do_video_falha_com_mensagem` | Trecho fora da duração → mensagem clara |
| `loop_desativado_nao_faz_seek` | Loop desligado não interfere |
| `usuario_troca_de_video_suspende_o_loop` / `troca_de_titulo_…` | Troca de vídeo detectada por ID ou por título |
| `precisao_com_seek_rapido` | Com seek de 50 ms, o retorno acontece entre −100 e +150 ms do tempo final |
| `alterar_trecho_durante_a_reproducao` | Troca de trecho sem parar o motor |
| `motor_em_tempo_real_repete_o_trecho` | `LoopEngine` real (coroutines, relógio real) por ~4 s |
| `TimeFormatTest`, `YouTubeUrlTest`, `SegmentValidatorTest` | Formatos de tempo, links do YouTube e validações |

Saída da execução:

```
PASSOU  LoopStateMachineTest.alterar_trecho_durante_a_reproducao (11 ms)
PASSOU  LoopStateMachineTest.buffering_nao_conta_como_reproducao (0 ms)
PASSOU  LoopStateMachineTest.cem_repeticoes_consecutivas (25 ms)
PASSOU  LoopStateMachineTest.desconexao_e_reconexao (0 ms)
PASSOU  LoopStateMachineTest.erro_permanente_para_sem_repetir (0 ms)
PASSOU  LoopStateMachineTest.erro_temporario_se_recupera (12 ms)
PASSOU  LoopStateMachineTest.erro_temporario_tem_limite_de_tentativas (5 ms)
PASSOU  LoopStateMachineTest.inicio_depois_do_fim_do_video_falha_com_mensagem (34 ms)
PASSOU  LoopStateMachineTest.loop_desativado_nao_faz_seek (0 ms)
PASSOU  LoopStateMachineTest.loop_do_video_completo (0 ms)
PASSOU  LoopStateMachineTest.nao_envia_seek_duplicado_enquanto_aguarda_confirmacao (0 ms)
PASSOU  LoopStateMachineTest.oito_horas_simuladas_com_travamentos (42 ms)
PASSOU  LoopStateMachineTest.pausar_e_continuar_pelo_aplicativo (0 ms)
PASSOU  LoopStateMachineTest.precisao_com_seek_rapido (2 ms)
PASSOU  LoopStateMachineTest.rede_restaurada_recarrega_o_video (0 ms)
PASSOU  LoopStateMachineTest.repeticao_por_quantidade (0 ms)
PASSOU  LoopStateMachineTest.reproducao_unica (0 ms)
PASSOU  LoopStateMachineTest.respeita_pausa_feita_pelo_controle_remoto (0 ms)
PASSOU  LoopStateMachineTest.seek_nao_suportado_nao_entra_em_ciclo_infinito (1 ms)
PASSOU  LoopStateMachineTest.sequencia_troca_de_video (0 ms)
PASSOU  LoopStateMachineTest.troca_de_titulo_suspende_loop_quando_nao_ha_id (0 ms)
PASSOU  LoopStateMachineTest.usuario_troca_de_video_suspende_o_loop (0 ms)
PASSOU  LoopEngineTest.motor_em_tempo_real_repete_o_trecho (4123 ms)
PASSOU  TimeFormatTest.aceita_formatos_comuns (6 ms)
PASSOU  TimeFormatTest.formata (0 ms)
PASSOU  TimeFormatTest.rejeita_formatos_invalidos (0 ms)
PASSOU  YouTubeUrlTest.extrai_id_de_varios_formatos (8 ms)
PASSOU  YouTubeUrlTest.le_tempo_inicial_do_link (0 ms)
PASSOU  YouTubeUrlTest.monta_links (3 ms)
PASSOU  YouTubeUrlTest.rejeita_links_invalidos (0 ms)
PASSOU  SegmentValidatorTest.inicio_maior_que_fim (0 ms)
PASSOU  SegmentValidatorTest.quantidade_de_repeticoes (0 ms)
PASSOU  SegmentValidatorTest.trecho_curto_demais_e_id_invalido (0 ms)
PASSOU  SegmentValidatorTest.trecho_fora_da_duracao (0 ms)
PASSOU  SegmentValidatorTest.trecho_valido (0 ms)
PASSOU  SegmentValidatorTest.video_completo_ignora_limites (0 ms)

Total: 36, passaram: 36, falharam: 0
```

Observação: a precisão medida vale para o simulador. No aparelho, o atraso do retorno será a
latência real do `seekTo` do YouTube mais o intervalo de leitura; **não há precisão de quadro**.

## 2. Compilação no Windows (08/12/2026)

| Item | Resultado |
|---|---|
| `gradlew.bat assembleDebug` | **BUILD SUCCESSFUL** — `app-debug.apk` (2,4 MB). A primeira tentativa falhou num atributo de tema inexistente (`android:windowSoundEffects`), que foi removido. |
| `gradlew.bat testDebugUnitTest` (JUnit 4 real) | **38 testes, 0 falhas** |
| Testes instrumentados (na TV/emulador) | Não executados: dependem do aparelho. |

## 3. Testes no aparelho real (08/12/2026)

Aparelho: **Xiaomi TV Box S 2ª geração (MiTV-AFKR0, "jaws")**, Android TV 14 (API 34), patch de
1/9/2026, ABI armeabi-v7a (32 bits), interface 1920×1080, YouTube para TV 8.03.302 com conta Premium.
Instalação e testes feitos pelo PC via ADB na rede (192.168.0.113:5555).

| Teste | Resultado |
|---|---|
| Instalação do APK (`adb install`) | OK |
| Acesso a notificações (`cmd notification allow_listener`) | OK — o listener ficou ativo; a TV não tem tela própria para isso |
| Diagnóstico estático | 14 verificações, 8 OK, 1 atenção, 0 falhas |
| Player incorporado carrega (sem erro 153) | **OK** — `onReady` com Referer `https://br.com.meulooptv` |
| Loop 0:10–0:20 no player incorporado | **OK** — volta 6 depois de ~1 min; memória do app ~160 MB (PSS) com o WebView |
| Sessão de mídia do YouTube oficial | OK — ações anunciadas: play, pause, seekTo (actions=382) |
| Teste ativo (pause, play, seekTo) | **OK** em todos os comandos |
| Loop 0:10–0:20 no YouTube oficial (Premium) | **OK após correção** — 9 voltas em 95 s, cada volta ≈ 10,5–11 s (trecho de 10 s + ~0,5–1 s de recarga do YouTube após o seek) |

**Problema encontrado e corrigido no aparelho:** o YouTube para TV publica o título do vídeo só
alguns segundos depois de começar (antes disso o campo vem vazio). A primeira versão interpretava
essa mudança como "outro vídeo" e suspendia o loop. Correção: o título vazio é ignorado, o título
de exibição é usado como alternativa e a troca de vídeo só é confirmada após 4 s. Dois testes
automáticos novos cobrem o caso (total: 38 testes).

Ainda pendentes no aparelho:

| # | Teste | Como fazer | Resultado |
|---|---|---|---|
| 1 | Instalação e ícone/banner na tela inicial | Instalar e procurar "Meu Loop TV" | |
| 2 | Diagnóstico estático | Diagnóstico → Atualizar; copiar o relatório | |
| 3 | Player incorporado carrega (sem erro 153) | Diagnóstico → Teste do player incorporado | |
| 4 | Loop 02:35–03:12 no player incorporado | Iniciar loop e observar 10 voltas | |
| 5 | Acesso a notificações | Pela TV ou `liberar-acesso-notificacoes.bat` | |
| 6 | YouTube oficial aceita pause/play/seekTo | Diagnóstico → Teste ativo do YouTube oficial | |
| 7 | Loop no YouTube oficial com Premium | Motor oficial, observar 10 voltas e ausência de anúncios | |
| 8 | 100 repetições consecutivas | Trecho de 5 s, ~10 min | |
| 9 | 1 hora contínua | Observar travamentos e memória (`adb shell dumpsys meminfo br.com.meulooptv`) | |
| 10 | 8 horas contínuas | Idem; tela não pode apagar | |
| 11 | Perda e volta do Wi-Fi | Desligar o roteador 1 min | |
| 12 | Pausa e retomada | OK no controle, Home e voltar ao app | |
| 13 | Reinício da TV | Reiniciar e abrir o app; os últimos valores devem estar preenchidos | |
| 14 | Navegação pelo controle | Todos os botões alcançáveis com setas, foco sempre visível | |
| 15 | Precisão dos limites | Filmar a tela e conferir o atraso do retorno | |

## 4. Limitações conhecidas

1. **Premium no player incorporado:** o WebView não usa a conta Google do aparelho, então o modo
   incorporado não aproveita o YouTube Premium e pode exibir anúncios.
2. **Vídeos com incorporação proibida ou restrição de idade** não tocam no player incorporado
   (erros 101/150). O app avisa e sugere o motor oficial.
3. **Motor oficial não validado:** depende de o app do YouTube para TV publicar uma sessão de mídia
   que aceite `seekTo`. O teste ativo responde isso no aparelho.
4. **Acesso a notificações:** algumas TVs não têm a tela de configuração; aí é preciso ADB uma vez.
5. **Abrir o YouTube a partir do serviço** (recuperação de erro no motor oficial) pode ser
   bloqueado pelo Android 10+ por regras de início de atividades em segundo plano. A Mi Box S de
   1ª geração (Android 9) não tem essa restrição; a de 2ª geração precisa ser verificada.
6. **Sem precisão de quadro:** o retorno depende da resposta do player do YouTube.
7. **Interface provisória:** a tela da PoC é funcional, mas a interface definitiva, o modo infantil
   com PIN, a biblioteca e o painel pelo celular são as Etapas 3 a 5.
8. **Digitar links no controle remoto é trabalhoso**; o painel pelo celular (Etapa 5) resolve.
