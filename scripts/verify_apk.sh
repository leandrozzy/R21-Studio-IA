#!/usr/bin/env bash
# Confirma que o APK contém as fontes abertas e NÃO contém materiais gráficos/sonoros próprios
# embutidos em assets/ ou res/raw (tudo deve ser gerado por código). Ícones internos de bibliotecas
# (media3-ui: exo_*, androidx: notification_*) são recursos de dependências, não materiais do usuário.
set -euo pipefail
APK="$1"
test -f "$APK" || { echo "APK não encontrado"; exit 1; }
LIST=$(unzip -Z1 "$APK")
echo "$LIST" | grep -q "^assets/fonts/BarlowCondensed-Bold.ttf$" || { echo "Fonte ausente no APK"; exit 1; }
BAD=$(echo "$LIST" | grep -E "^(assets/|res/raw/)" | grep -vE "^assets/(fonts|shaders|models|dexopt)/" || true)
if [ -n "$BAD" ]; then echo "Arquivos inesperados em assets/ ou res/raw:"; echo "$BAD"; exit 1; fi
APPMEDIA=$(echo "$LIST" | grep -E "\.(mp3|wav|ogg|m4a|mp4|mov|jpg|jpeg|webp)$" || true)
if [ -n "$APPMEDIA" ]; then echo "Mídia inesperada no APK:"; echo "$APPMEDIA" | head -20; exit 1; fi
echo "APK OK: gráficos e áudio são gerados por código; apenas fontes abertas incorporadas em assets/fonts."
