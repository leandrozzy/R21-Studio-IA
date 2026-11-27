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

# ---- OSNet (reidentificação de pessoas por aparência do corpo; licença MIT; Qualcomm AI Hub, ONNX float 256x128 -> embedding 512) ----
ZIPURL="https://qaihub-public-assets.s3.us-west-2.amazonaws.com/qai-hub-models/models/osnet/releases/v0.67.0/osnet-onnx-float.zip"
ZIPSHA=5f3b2b99d591f85cda2c34f38028ae08edd9ba15b7581fd961170f31f7dbbb21
OUT="$DIR/osnet.onnx"
if [ ! -s "$OUT" ]; then
  TMP="$(mktemp -d)"
  for i in 1 2 3; do curl -fL --retry 3 -o "$TMP/osnet.zip" "$ZIPURL" && break || sleep 5; done
  echo "$ZIPSHA  $TMP/osnet.zip" | sha256sum -c -
  unzip -q -o "$TMP/osnet.zip" -d "$TMP"
  python3 -m pip install -q onnx
  python3 - "$TMP/osnet-onnx-float/osnet_onnx/osnet.onnx" "$OUT" <<'PY'
import sys, onnx
m = onnx.load(sys.argv[1], load_external_data=True)   # junta os pesos externos (osnet.data) num único arquivo
onnx.save(m, sys.argv[2], save_as_external_data=False)
PY
  rm -rf "$TMP"
fi
ls -la "$OUT"
