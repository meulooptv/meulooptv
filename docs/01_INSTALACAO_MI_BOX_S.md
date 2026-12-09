# Instalação na Xiaomi Mi Box S

Não é preciso root, desbloqueio de bootloader nem alterar o firmware. Os nomes dos menus podem
variar um pouco entre a Mi Box S de 1ª geração (Android TV 8/9) e a de 2ª geração (Google TV).

## 1. Gerar o APK

No computador, siga [04_COMPILACAO_WINDOWS.md](04_COMPILACAO_WINDOWS.md). O arquivo final é
`saida\MeuLoopTV-poc-debug.apk`.

## 2. Escolher como levar o APK para a TV

### Opção A — pela rede, com ADB (recomendada para a fase de testes)

1. Na Mi Box S: **Configurações → Preferências do dispositivo → Sobre** e clique 7 vezes em
   **Versão** (aparece "Você agora é um desenvolvedor").
2. Volte a **Preferências do dispositivo → Opções do desenvolvedor** e ligue **Depuração USB**.
3. Anote o IP da TV em **Configurações → Rede e Internet** (ex.: 192.168.0.50). O computador
   precisa estar na mesma rede Wi-Fi.
4. No computador, dentro da pasta do projeto:
   ```bat
   scripts\instalar-na-tv.bat 192.168.0.50
   ```
5. Na primeira vez a TV pergunta **"Permitir depuração?"** — marque "Sempre permitir deste
   computador" e confirme. Se o script falhar nesse momento, rode-o de novo.

Se a TV não aceitar conexão ADB pela rede, use a opção B.

### Opção B — por pendrive

1. Copie o APK para um pendrive e conecte-o à Mi Box S.
2. Instale um gerenciador de arquivos pela Play Store da TV (ex.: "File Commander" ou "X-plore").
3. Libere a instalação: **Configurações → Preferências do dispositivo → Segurança e
   restrições → Fontes desconhecidas** → ative o gerenciador de arquivos.
4. Abra o APK pelo gerenciador e confirme a instalação.

## 3. Abrir o aplicativo

O **Meu Loop TV** aparece na lista de aplicativos da tela inicial (ícone azul com setas em
círculo). Para fixá-lo na linha de favoritos, segure OK sobre o ícone e escolha "Adicionar aos
favoritos" (o nome da opção varia conforme a versão).

## 4. (Opcional) Liberar o controle do YouTube oficial

O motor "YouTube oficial" precisa do **acesso a notificações**:

- Pela TV: Meu Loop TV → **Diagnóstico → Liberar acesso a notificações** e ative o Meu Loop TV
  na lista.
- Muitas TVs Android não têm essa tela. Nesse caso, com o ADB do passo 2A:
  ```bat
  scripts\liberar-acesso-notificacoes.bat 192.168.0.50
  ```

O aplicativo não lê nem guarda o conteúdo das notificações; o Android só exige esse acesso para
permitir controlar a sessão de mídia de outro app.

## 5. Rodar o diagnóstico e enviar o relatório

1. Meu Loop TV → **Diagnóstico**.
2. Use **Teste do player incorporado** e depois **Teste ativo do YouTube oficial**.
3. Volte ao diagnóstico; o relatório fica salvo na TV. Para trazê-lo ao computador:
   ```bat
   scripts\copiar-diagnostico.bat 192.168.0.50
   ```
   O arquivo vai para `saida\diagnostico.txt`. Ele mostra qual motor funciona no seu aparelho.

## Desinstalar

**Configurações → Apps → Meu Loop TV → Desinstalar**, ou `adb uninstall br.com.meulooptv`.
