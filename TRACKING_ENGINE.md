# Motor de rastreamento
Rastreador de **objeto único** iniciado pelo usuário, implementado em Kotlin puro (sem modelo de IA embutido; sem reconhecimento facial/biométrico).
Por quadro de análise (480 px por padrão; 320/640 conforme modo): predição alfa-beta → busca local multiescala por NCC de luminância contra modelo âncora (inicial) e adaptativo → refinamento → pontuação = 0,6·NCC + 0,4·histograma de aparência (croma/luma do uniforme, só dentro do clipe) − penalidade de distância → confiança; ambiguidade (segundo candidato distante e equivalente) reduz a confiança.
- **Perda:** após 3 quadros abaixo do limiar o alvo é dado como perdido; a reaquisição usa limiar estrito, janela que cresce com o tempo perdido e recusa casos ambíguos (não transfere para outra pessoa). Nunca extrapola sobre atleta invisível.
- **Cortes de cena:** assinatura 32×18 (diferença média + correlação); corte → estado perdido, reaquisição em quadro inteiro estrita, sem interpolação sobre o corte.
- **Para trás:** blocos de 4 s decodificados e processados em ordem reversa (memória limitada).
- **Saída:** amostras (PTS real, caixa normalizada em quadro "em pé", visível, confiança, origem, alfa) → suavização não causal por trecho + rampas → cache binário versionado.
- **Rotação:** aplicada ao quadro de análise; coordenadas já saem no referencial exibido.
Limitações: sem compensação de movimento global de câmera (janela adaptativa), sem pose (pés = base da caixa), uniformes idênticos próximos podem confundir; detecção de pessoas não incluída (ver MODELS.md). Métricas só em sintético (TESTING.md).
