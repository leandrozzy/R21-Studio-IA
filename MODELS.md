# Modelos de IA
## YOLOX-tiny (detector de pessoas e bola)
- Fonte oficial: https://github.com/Megvii-BaseDetection/YOLOX (release 0.1.1rc0, `yolox_tiny.onnx`), **licença Apache-2.0**; treinado no COCO (classe 0 = pessoa; classe 32 = "sports ball", usada só como evidência auxiliar).
- Tamanho: 20.219.662 bytes · SHA-256 `427cc366d34e27ff7a03e2899b5e3671425c262ea2291f88bb942bc1cc70b0f7` (verificado por `scripts/fetch_models.sh` e no CI).
- Formato ONNX, entrada 1×3×416×416 (BGR 0–255, letterbox 114), saída 3549×85 (decodificação própria em `YoloxCodec`).
- Runtime: ONNX Runtime Android 1.20.0 (MIT), CPU 4 threads. Operadores: padrão do ORT (sem delegados).
- O arquivo **não é versionado no Git**; o script baixa e confere o hash. Depois de instalado, tudo roda offline.
- Pré/pós-processamento validado: caixas do Kotlin ≈ caixas do ONNX Runtime/Python em captura real (testes locais; fixture não versionada por conter imagem de menor).
- Limitações: pessoas muito pequenas/distantes podem não ser detectadas; bola (≈10–20 px) é detectada de forma irregular — por isso só reforça evidência, nunca decide sozinha; classes de lance (passe, desarme, gol…) **não** existem no modelo.
- Rastreamento (`TargetTracker`) não usa rede neural própria: associação por detecção + aparência do uniforme + NCC + movimento global.

## OSNet (opcional, desligado por padrão)
- Reidentificação de pessoas por aparência do CORPO (não rosto), licença **MIT** (KaiyangZhou/deep-person-reid; ONNX float do Qualcomm AI Hub, release v0.67.0). Entrada 1×3×256×128 (RGB 0–1), saída 512 (normalizada). Zip verificado por SHA-256 `5f3b2b99…bb21` em `scripts/fetch_models.sh` (junta os pesos externos num único `osnet.onnx`).
- Usado só se ligado em Ajustes → Identificação: galeria personalizada aprendida dos cortes que o usuário confirma. **A tela 'Avaliar a identificação nos SEUS vídeos' compara cor × cor+IA** — não é recomendado depender dela sem ver o resultado.

## Avaliados antes de adotar
- **OSNet (reidentificação de pessoas, MIT; Qualcomm AI Hub, ONNX float 256×128 → embedding 512)**: testado em recortes reais do usuário (mesmo menino entre 3 quadros × técnico × outros). Semelhança do mesmo atleta 0,67–0,83, mas o técnico chegou a 0,73 contra ele — pior que o descritor de matiz atual (mesmo atleta 0,54–0,76 × outros ≤ 0,41). Sem conjunto anotado de colegas de camisa igual, não há evidência de ganho; **não embarcado**.
