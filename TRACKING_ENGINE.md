# Motor de rastreamento (v2.1)
Rastreador de **objeto único** guiado por **detector de pessoas** (YOLOX-tiny, ONNX Runtime), sem reconhecimento facial.
- **Velocidade**: só ~10 quadros/s são decodificados/convertidos e analisados (4/3/2 quadros pulados conforme Rápido/Equilibrado/Precisão); o resto é interpolado. A busca por correlação (NCC) por quadro foi removida (era o gargalo); cada quadro analisado faz uma única detecção local em torno da posição prevista.
- **Associação**: posição prevista (movimento próprio + deslocamento global da câmera por blocos) + tamanho + aparência do uniforme. Descritor v2: matiz ponderado por saturação + tons acromáticos por região (tronco/pernas), cores normalizadas entre bitmap e decodificador. Validado em 8 recortes reais: mesmo atleta 0,54–0,76 × outros ≤ 0,41 (o descritor v1 dava 0,55–0,65 × 0,54). Janela de busca ampla e maior tolerância durante o rastreio para quem está colado à previsão. Outro uniforme (tronco < limiar) nunca é associado; ambiguidade ⇒ não associa.
- **Modo autônomo**: sem seleção manual. O rastreador começa "procurando" e varre o quadro (inteiro + 2 mosaicos) comparando com as referências do atleta; só trava após 3 confirmações consecutivas; depois segue o vídeo todo e, se travou tarde, recupera o trecho anterior com um passe curto para trás.
- **Perda**: sem detecção associada por mais de 2 quadros analisados ⇒ oculto; volta a procurar. Corte de cena ⇒ perdido (sem interpolar sobre o corte).
- **Saída**: amostras (PTS real, caixa, visível, confiança) → suavização zero-fase por trecho + rampas → cache binário versionado; sinais de câmera/bola para o detector de lances.
- Sem detector disponível, cai para o rastreador clássico NCC (`PlayerTracker`).
**Testes (sintético, lógica de associação com detector "oráculo")**: com referências, cobertura 233/240, IoU ≈ 0,99, 0 trocas; sem a referência presente, 0% de marcação; com 1 a cada 3 quadros, IoU ≈ 0,95. **Tempo no aparelho: não medido.**

**Diagnóstico**: cada rastreio registra contadores (quadros, detecções, associados, descartados por uniforme/pontuação, ambíguos, perdas, reencontros), exibidos no cartão do projeto, para ajustar com dados reais.
