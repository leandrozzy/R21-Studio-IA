# R21 Studio IA

App Android nativo (Kotlin + Jetpack Compose) que transforma um **vídeo bruto** em um vídeo de redes sociais com seta/indicador que **segue o jogador de verdade**, tarja, textos, abertura/encerramento, trilha e efeitos sonoros — tudo **gerado por código no próprio celular**, offline e sem custo.

> O único arquivo de entrada é o vídeo. Não há logos, fontes, músicas, imagens ou templates para providenciar.

## Fluxo
1. **Novo vídeo** / **Editar em lote** → escolha vídeos (seletor do sistema, acesso persistente) ou compartilhe de outro app.
2. Toque no atleta (ou desenhe a caixa) em qualquer instante; em lote, segue direto para o próximo vídeo.
3. Escolha modalidade/atleta, textos (todos editáveis/vazios), estilo (18 modelos ou Automático), enquadramento, áudio e qualidade.
4. **GERAR** → fila persistente (WorkManager, serviço em primeiro plano): rastreia, renderiza, salva em `Movies/R21 Studio`.

## Documentação
[ARCHITECTURE](ARCHITECTURE.md) · [BUILD](BUILD.md) · [TESTING](TESTING.md) · [TRACKING_ENGINE](TRACKING_ENGINE.md) · [VIDEO_ENGINE](VIDEO_ENGINE.md) · [GRAPHICS_ENGINE](GRAPHICS_ENGINE.md) · [AUDIO_ENGINE](AUDIO_ENGINE.md) · [MODELS](MODELS.md) · [PRIVACY](PRIVACY.md) · [LICENSES](LICENSES.md) · [KNOWN_LIMITATIONS](KNOWN_LIMITATIONS.md) · [CHANGELOG](CHANGELOG.md) · [STATUS](STATUS.md)

## Instalação do APK
GitHub → **Actions** → execução bem-sucedida de *Android CI* → **Artifacts** → `r21-studio-ia-apk-e-relatorios` → extraia → instale `app-debug.apk` (autorize "fontes desconhecidas"). Veja BUILD.md sobre assinatura para atualizar sem perder dados.
