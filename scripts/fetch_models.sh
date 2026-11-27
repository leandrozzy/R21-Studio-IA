#!/usr/bin/env bash
# Baixa e VERIFICA (SHA-256) os modelos embutidos no APK. Nenhum vídeo/dado é enviado; apenas download do arquivo público.
# YOLOX-tiny (Megvii, licença Apache-2.0), exportado para ONNX pelos autores (release 0.1.1rc0), treinado no COCO (classe 0 = pessoa).
set -euo pipefail
DIR="$(cd "$(dirname "$0")/.." && pwd)/app/src/main/assets/models"
mkdir -p "$DIR"
NAME=yolox_tiny.onnx
URL="https://github.com/Megvii-BaseDetection/YOLOX/releases/download/0.1.1rc0/$NAME"
SHA=427cc366d34e27ff7a03e2899b5e3671425c262ea2291f88bb942bc1cc70b0f7
if [ -f "$DIR/$NAME" ] && echo "$SHA  $DIR/$NAME" | sha256sum -c - >/dev/null 2>&1; then echo "$NAME já verificado"; exit 0; fi
for i in 1 2 3; do curl -fL --retry 3 -o "$DIR/$NAME" "$URL" && break || sleep 5; done
echo "$SHA  $DIR/$NAME" | sha256sum -c -
