# Compilação no Windows

> Compilado com sucesso em 08/12/2026 neste PC (Windows 11): JDK 17 (Temurin) em
> `%LOCALAPPDATA%\Android\jdk17`, Android SDK em `%LOCALAPPDATA%\Android\Sdk` (platform 35,
> build-tools 34.0.0, platform-tools) e Android Studio instalado. `scripts\compilar.bat` já encontra
> esse JDK sozinho.

## 1. Instalar o Android Studio (uma vez)

1. Baixe em https://developer.android.com/studio e instale com as opções padrão.
2. Abra o Android Studio uma vez e conclua o assistente inicial (ele baixa o Android SDK para
   `%LOCALAPPDATA%\Android\Sdk`).
3. O Android Studio já traz o Java (JBR, versão 17 ou mais nova) em
   `C:\Program Files\Android\Android Studio\jbr`.

## 2. Opção A — compilar pelo Android Studio

1. **File → Open** e escolha a pasta `MeuLoopTV` (a que contém `settings.gradle.kts`).
2. Aguarde a sincronização do Gradle (na primeira vez baixa o Gradle 8.11.1 e as dependências; leva
   alguns minutos). Se o Android Studio pedir para instalar o "Android SDK Platform 35" ou aceitar
   licenças, aceite.
3. Se ele oferecer atualizar o Android Gradle Plugin, **recuse** por enquanto (as versões foram
   escolhidas para serem compatíveis entre si).
4. **Build → Build App Bundle(s) / APK(s) → Build APK(s)**.
5. O APK fica em `app\build\outputs\apk\debug\app-debug.apk`.

## 3. Opção B — compilar pela linha de comando

Com o Android Studio já instalado e aberto pelo menos uma vez:

```bat
cd C:\caminho\para\MeuLoopTV
scripts\compilar.bat
```

O script:
- usa o Java do Android Studio, se `JAVA_HOME` não estiver definido;
- cria `local.properties` apontando para `%LOCALAPPDATA%\Android\Sdk`, se ainda não existir;
- executa `gradlew.bat assembleDebug`;
- copia o resultado para `saida\MeuLoopTV-poc-debug.apk`.

Equivalente manual:

```bat
set JAVA_HOME=C:\Program Files\Android\Android Studio\jbr
copy local.properties.example local.properties   (e ajuste o caminho do SDK)
gradlew.bat assembleDebug
```

## 4. Testes automáticos

```bat
scripts\testes.bat
```
(ou `gradlew.bat testDebugUnitTest`). Relatório em
`app\build\reports\tests\testDebugUnitTest\index.html`. Não precisam da TV.

## 5. Problemas comuns

| Mensagem | Solução |
|---|---|
| `JAVA_HOME is not set` | Defina `JAVA_HOME` para a pasta `jbr` do Android Studio. |
| `SDK location not found` | Crie `local.properties` (veja `local.properties.example`). |
| `Failed to find target with hash string 'android-35'` | No Android Studio: **Tools → SDK Manager** → marque "Android 15 (API 35)". |
| `Unsupported class file major version` | O Java é antigo; use o do Android Studio (17+). |
| Erro de licença do SDK | `"%LOCALAPPDATA%\Android\Sdk\cmdline-tools\latest\bin\sdkmanager.bat" --licenses` |

## 6. APK de diagnóstico × APK de instalação

Nesta etapa os dois são o **mesmo APK de debug**: ele já traz a tela de diagnóstico e os dois
motores. Depois que o diagnóstico na Mi Box S disser qual motor funciona, a Etapa 4 gera o APK
definitivo (`gradlew.bat assembleRelease`, hoje assinado com a chave de debug para facilitar a
instalação).
