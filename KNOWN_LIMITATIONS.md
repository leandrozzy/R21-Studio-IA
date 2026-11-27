# Limitações conhecidas (honestas)
## Edição Autônoma
- **Nada disto foi executado em aparelho** (sem emulador/KVM no ambiente): análise com ONNX Runtime, decodificação de áudio/vídeo, mixagem, exportação multi-fonte, revisão do MP4 e UI foram compilados e testados só por unidade/lógica.
- Tempo de análise/renderização, memória, temperatura e taxa de falhas **não foram medidos**; nenhuma meta foi alcançada/medida. Teste conjunto anotado com vídeos reais: **não realizado** (não há vídeos reais no ambiente).
- Classificação de lances é heurística e conservadora: só velocidade, condução, drible e finalização "prováveis" (esta última exige a bola detectada) ou "ação em destaque". Gol, passe, assistência, desarme, roubada, cabeceio e defesa **não são detectados automaticamente**.
- Bola: detecção irregular (modelo COCO genérico, objeto minúsculo). Sem ela, finalização/condução/drible não são sugeridos.
- Música: sem time-stretch (o ritmo não é alterado); alinhamento é por escolha do trecho e ajuste de emendas às batidas (±0,4 s). Transições são faixas gráficas sobre cortes secos (não há crossfade de vídeo).
- Revisão do arquivo final checa duração, resolução, trilhas, quadros pretos (amostras), silêncio e clipping reais; "overlays aderentes ao tracking" e "textos na área segura" são garantidos por construção do layout, não por análise de pixels.
- Importação de pasta inteira não implementada (seleção múltipla de arquivos sim). Proxies leves: a análise usa quadros reduzidos (480–800 px); não há arquivo proxy em disco.
- Uniforme igual ao de outro atleta no mesmo quadro: o app prefere não identificar; isso reduz cobertura.
## Geral
- **Não validado em aparelho**: decodificação MediaCodec, exportação Media3 (inclusive `GaussianBlurWithFrameOverlaid`, mix de WAV, H.265, 4K), prévia ExoPlayer com efeitos e UI foram só compilados/analisados; não afirmamos teste no ROG Phone 5s.
- Rastreamento clássico (sem IA): pode perder/confundir com uniformes iguais ou oclusões longas; precisão em futebol real **não medida**. Sem compensação de câmera, sem pose.
- Sem detector automático de pessoas; sem rastreamento de bola; sem detecção automática de eventos (lances só por escolha do usuário; marcação de instante via prévia).
- Replay, câmera lenta, congelar, editor avançado de timeline (trim livre, desfazer/refazer), zoom por pinça na seleção: **não implementados** (trim existe só no modelo `JobConfig`).
- Abertura/encerramento são cartões sobre o vídeo (sem vinheta separada).
- Instrumented tests/emulador/modo avião automatizado: não executados aqui.
- APK debug; ver BUILD.md para assinatura persistente.
