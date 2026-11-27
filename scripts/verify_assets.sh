#!/usr/bin/env bash
# Verifica que as fontes abertas incorporadas e a licença estão presentes e íntegras.
set -euo pipefail
D=app/src/main/assets/fonts
for f in BarlowCondensed-Bold.ttf BarlowCondensed-SemiBold.ttf BarlowCondensed-ExtraBold.ttf OFL.txt; do
  test -s "$D/$f" || { echo "FALTA: $D/$f"; exit 1; }
done
grep -q "SIL Open Font License" "$D/OFL.txt" || { echo "OFL.txt inválido"; exit 1; }
echo "Recursos OK"
sha256sum "$D"/*.ttf
