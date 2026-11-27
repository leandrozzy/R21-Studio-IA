# Arquitetura
Módulo Gradle único `:app` organizado por pacotes (separação lógica; dividir em módulos Gradle é um passo futuro sem mudança de API):

| Pacote | Responsabilidade |
|---|---|
| `domain` | Modelos (NBox, Track, VideoInfo), `JobConfig` (JSON), 18 presets, catálogo, `FramingPlan`, `MarkerLogic`, tamanhos de saída |
| `tracking` | Decodificação (`MediaFrameSource`), rastreador (`PlayerTracker`), pipeline frente/trás, suavização, cache binário |
| `graphics` | Cena compartilhada `SceneRenderer`; indicadores, pés, tarjas, aberturas/encerramentos, fundos, fontes |
| `audio` | `Synth`: trilhas (4 estilos), efeitos, WAV PCM, ducking |
| `render` | `Exporter` (Media3 Transformer), `SceneOverlay`, `FramingMatrix`, `MediaStoreSaver` |
| `data` | Room (perfis, jobs, estilos), DataStore (ajustes) |
| `work` | `ProcessWorker` + `Queue` (WorkManager, foreground) |
| `ui` | Compose (MVVM leve: `StudioViewModel`), telas |
| `text`, `cover`, `backup` | Textos de publicação, capas, backup SAF |

**Princípio central:** `SceneRenderer.draw(canvas, W, H, tUs)` é função pura do timestamp de mídia. A prévia (Compose Canvas sobre ExoPlayer com os mesmos efeitos de enquadramento) e a exportação (`BitmapOverlay` dentro do Transformer) chamam exatamente esse código. Nenhuma captura de tela da UI é usada.

**Fila:** cada vídeo é um `JobEntity` (estados: aguardando seleção, pronto, analisando, rastreando, revisão, renderizando, finalizando, concluído, pausado, cancelado, erro). Falha individual não interrompe a fila (o worker sempre retorna sucesso e grava o erro no job).
**Cache:** `tracks/<sha1(uri,tamanho,duração,seleção,modo,engine)>.trk`; mudar texto/cor/estilo não repete a análise.
