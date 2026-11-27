# Testes
`./gradlew :app:testDebugUnitTest` (JVM, determinísticos). Inclui, além dos testes abaixo: `TargetTrackerTest` (oclusão, saída do quadro, corte de cena, identidade com uniformes diferentes, movimento de câmera nos dois passes), `YoloxCodecTest`, `MusicAnalyzerTest`, `AudioMixTest`, `MomentTest`, `DirectorTest`, `TimelineTest`, `PlanRendererTimelineTest`.
- **Rastreador** (`PlayerTrackerTest`) em vídeo sintético com pan de câmera, distrator de uniforme diferente, oclusão total e corte de cena: IoU médio ≈ 0,94, cobertura 240/240, trecho para trás IoU ≈ 0,94, marcador some sob oclusão total, 0 trocas de identidade, corte detectado no quadro exato.
- **Áudio** (`SynthTest`): 4 estilos, tamanho exato, sem clipping, não silencioso, determinístico.
- **Domínio** (`DomainTest`): enquadramento (fit/crop/seguir), mapeamento de coordenadas, interpolação sem atravessar cortes/lacunas, suavização e rampas, cache binário, regras do marcador, JSON de configuração, tamanhos de saída, 18 presets/catálogo, regras do gerador de textos.

**Limite honesto:** vídeo sintético **não** comprova precisão em futebol real. Decodificação (MediaCodec), exportação (Media3), prévia e UI exigem aparelho/emulador e **não foram executadas neste ambiente** (sem KVM/emulador).

## Roteiro de teste físico (ASUS ROG Phone 5s, Android 13)
1. Instale o APK; abra o app; permita notificações.
2. Início → Novo vídeo → escolha um clipe real (com e sem áudio; vertical e horizontal).
3. Toque no jogador; confirme; escolha 2 estilos diferentes; GERAR. Observe notificação e progresso real.
4. Abra o resultado em `Movies/R21 Studio`: verifique duração, áudio, seta acompanhando, sumiço da seta quando o jogador sai/oclusão, tarja e textos sem corte.
5. Repita em lote com 2 vídeos; cancele um no meio; reinicie o app durante a fila.
6. Ative **modo avião** e gere outro vídeo (deve funcionar).
7. Projetos → Abrir → prévia animada; Nova versão (deve pular o rastreamento — mais rápido); Capas; Textos.
8. Teste enquadramentos: fundo gráfico, fundo desfocado (experimental), recorte, seguir atleta; 4K e H.265 se suportado.
9. Anote falhas (código de erro aparece no cartão do projeto).
