# Motor de vídeo
Media3 Transformer 1.5.1. `Composition` com sequência de vídeo (clipping opcional) + sequência de áudio gerado (WAV) mixados pelo Transformer.
Efeitos de vídeo (ordem): `FramingMatrix` (MatrixTransformation dependente do PTS; região = fit/crop/seguir) → `Presentation` (stretch para a saída; a região já tem a proporção certa) → [`FrameDropEffect` se FPS limitado] → `OverlayEffect(SceneOverlay)`.
`FIT_BLUR`: `Presentation` + `GaussianBlurWithFrameOverlaid` (experimental; em erro o app refaz com fundo gráfico e avisa). `FIT_GRAPHIC`: o `SceneRenderer` pinta fundo esportivo apenas fora do retângulo do vídeo.
Codificação H.264/AAC (H.265 se houver encoder), bitrate por qualidade, resolução reduzida automaticamente se o encoder não suportar, HDR → SDR por OpenGL. Salvamento via MediaStore (IS_PENDING, nomes únicos, parcial removido). Abertura/encerramento são cartões desenhados sobre o próprio vídeo (sem clipes separados).
Não implementado: replay/câmera lenta/congelamento (ver KNOWN_LIMITATIONS).
