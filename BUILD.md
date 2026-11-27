# Build
Requisitos: JDK 17+ (testado com 21), Android SDK (platform 35, build-tools 35.0.0). Dependências fixadas em `gradle/libs.versions.toml`.
```
echo "sdk.dir=/caminho/android-sdk" > local.properties
bash scripts/fetch_models.sh          # baixa e verifica (SHA-256) o YOLOX-tiny (não é versionado no Git)
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleRelease        # app/build/outputs/apk/release/app-release.apk
bash scripts/verify_assets.sh && bash scripts/verify_apk.sh app/build/outputs/apk/release/app-release.apk
```
## CI (GitHub Actions)
`Android CI` (push em `desenvolvimento` ou manual): SDK, modelos verificados, lint, testes, **APK release**, verificação do APK e da assinatura, artifact ZIP.

## Atualizar por cima sem perder dados (assinatura persistente) — configurar UMA vez
O Android só aceita atualizar um app se o APK novo tiver a **mesma assinatura** do instalado. Por isso o CI assina o release com **sua** chave, guardada em *secrets* (nunca no Git):
1. GitHub → **Actions** → **Gerar chave de assinatura (rodar UMA vez)** → *Run workflow*.
2. Baixe o artifact `r21-chave-de-assinatura-PRIVADO`, abra `LEIA-ME.txt` e `keystore.b64`.
3. **Settings → Secrets and variables → Actions → New repository secret** e crie: `KEYSTORE_B64` (conteúdo de keystore.b64), `KEYSTORE_PASSWORD`, `KEY_ALIAS` (= `r21`), `KEY_PASSWORD` (mesmo valor da senha).
4. Apague a execução do workflow de chave e **guarde uma cópia da keystore em local seguro** (se perdê-la, não será possível atualizar por cima).
5. Rode `Android CI`. O log mostrará a impressão digital (SHA-256) do certificado; ela deve ser sempre a mesma. O `versionCode` sobe a cada execução (número da run), então cada APK novo instala por cima.
Sem esses secrets o CI avisa e assina com chave temporária (instala, mas **não** atualiza por cima de outra build).
