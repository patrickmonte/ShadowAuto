# Como contribuir com o ShadowAuto

Obrigado pelo interesse em melhorar o **ShadowAuto**!

## Reportar problemas
Use os modelos de [issues](../../issues/new/choose). Informe sempre:
- A versão do ShadowAuto e o **Android real** da central (em *Ajustes → Sobre*).
- Modelo da central multimídia e veículo.
- O diagnóstico exportado (*Ajustes → Sistema → Exportar diagnóstico*), se aplicável.

## Compilar localmente

Requisitos: JDK 17 e Android SDK (`compileSdk 35`, `minSdk 16`, `targetSdk 28`).

```bash
./gradlew assembleDebug
# APK gerado em app/build/outputs/apk/debug/
```

## Diretrizes de código
- **Compatibilidade (API 16+):** qualquer API superior ao Android 4.1 deve ficar protegida por `if (Build.VERSION.SDK_INT >= ...)`.
- **Java 8 sem lambdas** nem `java.util.Objects` / `StandardCharsets` para manter compatibilidade ampla em centrais multimídia antigas e Android 9.
- **Zero dependências externas** e sem Google Play Services.
- **Idioma padrão:** Português do Brasil (`pt-BR`), mantendo as chaves base em `app/src/main/assets/i18n/pt.txt`.

## Estrutura principal (`app/src/main/java/com/stradaos/launcher/`)
- `Main.java` — tela inicial, ajustes, diálogos e integração dos módulos
- `LocalMusic.java` / `LocalMusicService.java` / `MusicPicker.java` — player MP3 integrado (USB e memória interna) com `MediaSession`
- `SplitMusicActivity.java` — modo Tela Dividida (Waze + Música em fonte gigante e alto contraste)
- `TripComputer.java` — computador de bordo (Trip A / Trip B)
- `SpeedVolume.java` — ajuste automático de volume por velocidade (SDV/GALA)
- `NightDimmer.java` — filtro noturno / escurecimento de tela
- `SpeedAlert.java` — alerta visual e sonoro de velocidade
- `Updates.java` — verificação de novas versões via GitHub Releases

## Publicar uma versão
1. Atualize `versionCode` e `versionName` em `app/build.gradle`.
2. Crie o changelog em `changelogs/X.Y.Z.md`.
3. Faça commit e push para `main` (ou envie a tag `vX.Y.Z`).
4. O GitHub Actions compila o APK assinado, cria o Release e atualiza `update.json`.
