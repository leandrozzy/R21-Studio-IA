#!/usr/bin/env bash
# Confirma que o APK contém as fontes e NÃO contém imagens/áudios/vídeos de terceiros embutidos.
set -euo pipefail
APK="$1"
test -f "$APK" || { echo "APK não encontrado"; exit 1; }
LIST=$(unzip -l "$APK")
echo "$LIST" | grep -q "assets/fonts/BarlowCondensed-Bold.ttf" || { echo "Fonte ausente no APK"; exit 1; }
if echo "$LIST" | grep -Eiq "\.(mp3|wav|ogg|m4a|mp4|mov|jpg|jpeg|png|webp)$" ; then
  echo "Aviso: arquivos de mídia no APK:"; echo "$LIST" | grep -Ei "\.(mp3|wav|ogg|m4a|mp4|mov|jpg|jpeg|png|webp)$" || true
  echo "Nenhum recurso gráfico/sonoro de terceiros é permitido: tudo deve ser gerado por código."; exit 1
fi
echo "APK OK: gráficos e áudio são gerados por código; apenas fontes abertas incorporadas."
