# COSMY REC

Gravador de tela Android (Kotlin nativo, **sem bibliotecas externas**) com o **COSMY SMART ENGINE**:
perfis SUPER LIGHT / LIGHT / PERFORMANCE / ULTRA escolhidos pelas capacidades reais do hardware.

## Gerar o APK pelo GitHub (sem instalar nada)
1. Crie um repositório no GitHub e envie **todo o conteúdo desta pasta** (inclusive a pasta oculta `.github`).
2. Abra a aba **Actions** → workflow **Build COSMY REC** (roda sozinho a cada push; ou clique em *Run workflow*).
3. Quando terminar (~5 min), abra a execução e baixe em **Artifacts**:
   - `COSMY-REC-debug-apk` → APK de teste
   - `COSMY-REC-release-apk` → APK otimizado (R8), assinado com chave debug (só para testes)
4. No celular: permita "instalar apps desconhecidos" e instale o APK.

## Compilar localmente
Android Studio (Ladybug+) → *Open* nesta pasta → Run. Ou: `gradle assembleDebug` (Gradle 8.9, JDK 17).

## Publicar na Google Play
Crie sua chave (`keytool -genkey ...`), configure `signingConfigs` em `app/build.gradle.kts`
(use GitHub Secrets, nunca suba o .jks) e gere o AAB com `gradle bundleRelease`.
Ícone 512x512 para a loja: `docs/play_store_icon_512.png`. Em "Foreground service" a Play pede
declaração de uso: *mediaProjection* (gravação de tela) e *specialUse* (bolha flutuante).

## Estrutura
- `SmartEngine.kt` – detecta RAM/encoder/resoluções/FPS/bitrate reais, recomenda e valida perfis
- `Recorder.kt` – VirtualDisplay → MediaCodec (hardware) → MediaMuxer; áudio interno + mic (AAC), pausa/continua
- `RecorderService.kt` – Foreground Service (MediaProjection), aviso de pouco espaço, finalização segura, screenshots
- `BubbleService.kt` – bolha flutuante (WindowManager)
- `MainActivity / SettingsActivity / LibraryActivity` – telas (temas escuro/claro/automático)
- Imagens de referência em `app/src/main/res/drawable-nodpi` (`cosmy_hero.jpg`, `cosmy_bg.jpg`)

## Limitações conhecidas (do Android, não do app)
- Android 14+ pede autorização de captura a cada gravação.
- Áudio interno exige Android 10+ e alguns apps/jogos o bloqueiam.
- A bolha aparece no vídeo gravado (é uma janela do sistema); use "–" para minimizá-la.
- Screenshot durante a gravação usa a resolução da gravação.
- FPS real depende da tela (Hz) e do jogo; o monitor mostra o FPS efetivamente entregue.
