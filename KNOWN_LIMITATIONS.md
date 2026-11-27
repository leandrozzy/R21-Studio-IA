# Limitações conhecidas (honestas)
- **Não validado em aparelho**: decodificação MediaCodec, exportação Media3 (inclusive `GaussianBlurWithFrameOverlaid`, mix de WAV, H.265, 4K), prévia ExoPlayer com efeitos e UI foram só compilados/analisados; não afirmamos teste no ROG Phone 5s.
- Rastreamento clássico (sem IA): pode perder/confundir com uniformes iguais ou oclusões longas; precisão em futebol real **não medida**. Sem compensação de câmera, sem pose.
- Sem detector automático de pessoas; sem rastreamento de bola; sem detecção automática de eventos (lances só por escolha do usuário; marcação de instante via prévia).
- Replay, câmera lenta, congelar, editor avançado de timeline (trim livre, desfazer/refazer), zoom por pinça na seleção: **não implementados** (trim existe só no modelo `JobConfig`).
- Abertura/encerramento são cartões sobre o vídeo (sem vinheta separada).
- Instrumented tests/emulador/modo avião automatizado: não executados aqui.
- APK debug; ver BUILD.md para assinatura persistente.
