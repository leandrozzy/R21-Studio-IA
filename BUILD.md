# Build
Requisitos: JDK 17+ (testado com 21), Android SDK (platform 35, build-tools 35.0.0). Dependências fixadas em `gradle/libs.versions.toml` (AGP 8.7.3, Kotlin 2.0.21, Compose BOM 2024.12.01, Media3 1.5.1, Room 2.6.1, WorkManager 2.10.0).
```
echo "sdk.dir=/caminho/android-sdk" > local.properties
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
bash scripts/verify_assets.sh && bash scripts/verify_apk.sh app/build/outputs/apk/debug/app-debug.apk
```
## CI (GitHub Actions)
`.github/workflows/android.yml`: `workflow_dispatch` + push em `desenvolvimento`; JDK 17, SDK, cache Gradle, verificação de fontes, lint, testes, APK, verificação do APK, artifact ZIP (APK + relatórios, 14 dias). Sem secrets, sem recursos pagos.

## Assinatura persistente (atualizar sem perder dados)
O APK debug de runners efêmeros pode ter assinatura diferente a cada build → o Android recusa atualizar por cima (seria preciso desinstalar e perder dados). Para distribuição contínua:
1. Gere uma keystore **localmente** (`keytool -genkeypair -v -keystore r21.jks -alias r21 -keyalg RSA -keysize 2048 -validity 10000`) e guarde-a com segurança. **Nunca** a commite.
2. No GitHub → Settings → Secrets: `KEYSTORE_B64` (`base64 -w0 r21.jks`), `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.
3. Adicione ao workflow um passo que decodifique a keystore e uma `signingConfig` de release lendo variáveis de ambiente. Enquanto isso não for feito, desinstale a versão anterior antes de instalar outra (faça backup em Ajustes → Backup).
