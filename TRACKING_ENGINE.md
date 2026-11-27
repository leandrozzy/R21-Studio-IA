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

## v2.2 — multidão e vários cortes
- **Continuidade manda** durante o rastreio: só é alvo quem ocupa a posição prevista (IoU/distância); aparência confirma. Quem está longe da previsão nunca é aceito.
- **Outros jogadores** são acompanhados (trilhas simples) e uma detecção explicada pela trilha contínua de outro jogador não pode virar o alvo (colega de camisa igual cruzando o caminho). Teste sintético: 0 migrações e volta ao alvo certo.
- **Vários pontos de seleção**: marque o jogador no início de cada corte; cada ponto rastreia para frente e para trás até o meio do caminho até o ponto vizinho (teste: 2 cortes, cobertura 197/200, IoU 0,99).
- **Autônomo**: "Marcar atleta" por vídeo (pontos salvos só no aparelho) quando as referências de uniforme não combinam (ex.: outra luz/uniforme).

## v3 — ByteTrack + galeria
- **MultiTracker** (estilo ByteTrack, MIT, reimplementado): rastreia TODOS os jogadores com id próprio, associação em 2 etapas por IoU, compensação de câmera, trilhas confirmadas após 2 acertos. O alvo é uma trilha: outro jogador não "rouba" o alvo; se a trilha some, o app oculta e só reencontra por aparência com período de prova na MESMA trilha; a trilha antiga reaparecendo religa na hora.
- **Galeria de embeddings (opcional)**: OSNet aprende o atleta dos cortes confirmados; usada como evidência extra ao reencontrar.
- **Avaliação no aparelho** (Ajustes): leave-one-out com as suas marcações; mostra certos × pessoa errada × não achou, para cor e cor+IA.
- **Não implementado**: pose (chute/pé exato), detector de bola treinado para futebol, leitura do número da camisa (os uniformes não têm).
