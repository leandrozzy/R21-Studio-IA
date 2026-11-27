# Editor Autônomo (Prompt 02) — arquitetura, compatibilidade e migração

## Auditoria do projeto existente (preservado)
Projeto 100% Android nativo (Kotlin/Compose). Nada de PWA/Capacitor/servidor. Todos os fluxos anteriores (Estúdio, Projetos, Biblioteca, Ajustes, perfis, backup, capas, textos, replay/lenta/congelar, tracking com detector) continuam intactos: o Editor Autônomo é um módulo novo (`br.r21.studio.auto`, `ui/Auto*`) que reutiliza decodificação, tracker, motor gráfico, Media3 e MediaStore.

## Pipeline
`importar (SAF, URIs persistentes, duplicatas por hash visual 8×8×6 quadros)` → `varredura com YOLOX-tiny (ONNX Runtime) casando o UNIFORME (histogramas de tronco/pernas, sem rosto) com as referências do atleta` → `TargetTracker (detector + NCC + compensação do movimento global da câmera) a partir da melhor semente e de sementes em lacunas` → `sinais: câmera, bola (classe COCO "sports ball", só evidência auxiliar), nitidez` → `MomentDetector (momentos ranqueados, rótulos conservadores)` → `Director (plano editorial JSON v1 + validador)` → `PlanRenderer (Media3 multi-fonte; mixagem de áudio própria)` → `OutputValidator (decodifica o MP4 final)`.

| Componente | Arquivo | Teste unitário |
|---|---|---|
| Análise musical (FFT, onsets, BPM, grade de batidas, energia, clímax) | `auto/MusicAnalyzer.kt` | `MusicAnalyzerTest` |
| Mixagem (fades, normalização, ducking sidechain, limitador) | `auto/AudioMix.kt` | `AudioMixTest` |
| Momentos/classificação/qualidade | `auto/MomentDetector.kt` | `MomentTest` |
| Plano editorial + validador | `auto/Plan.kt` | `DirectorTest` |
| Diretor (gancho, clímax ~60–70%, variedade, batidas, slow-mo só com FPS≥50) | `auto/Director.kt` | `DirectorTest` |
| Associação/identidade/oclusão/saída de quadro/corte | `tracking/TargetTracker.kt` | `TargetTrackerTest` |
| Codec YOLOX | `tracking/PersonDetector.kt` | `YoloxCodecTest` |

## Matriz de compatibilidade (o que foi e não foi verificado)
| Item | Estado |
|---|---|
| Compilação/CI/testes JVM | verificado |
| YOLOX-tiny: decodificação validada contra o Python/ONNX Runtime numa captura real (caixas idênticas) | verificado (JVM + Python) |
| Execução do ONNX Runtime/MediaCodec/Media3/WorkManager no Android | **não executado em aparelho** |
| NNAPI/GPU | não usado (CPU, 4 threads); sem presumir aceleradores |
| FFmpeg | não usado (Media3/MediaCodec bastam; sem dependências descontinuadas) |
| SAM 2 | não portado (inviável demonstrar no aparelho); tracker compacto + detector leve |

## Plano de migração e rollback
Banco Room v1→v2 por migração **aditiva** (`Migrations.kt`): perfis/jobs/estilos preservados. Rollback: voltar ao commit anterior ao merge desta evolução (branch `desenvolvimento`; `main` intocada).

## Regras de honestidade implementadas em código
- Nunca marca gol/assistência/passe/desarme automaticamente (`MomentType.autoSuggest=false`); rótulo na tela só com confiança ≥ 0,7 e nunca "gol" (validador rejeita).
- Atleta incerto ⇒ sem seta e sem corte; uniforme igual a outro jogador ⇒ amostra ignorada e avisada.
- Material insuficiente ⇒ vídeo mais curto ou nenhum vídeo, nunca preenchimento.
- Câmera lenta só com fonte ≥ 50 fps (validador rejeita o contrário).
- Arquivo final reprovado na revisão ⇒ status FALHOU (não "concluído").
