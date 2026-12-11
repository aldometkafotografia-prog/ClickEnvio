# ClickEnvio

App Android para fotógrafos de esporte: **baixa as fotos direto da câmera pelo cabo USB‑OTG, aplica um preset e envia para a Foco Radical** — tudo no celular, sem notebook.

> Este é um app independente; não é um aplicativo oficial da Foco Radical. O envio é feito pelo próprio site da plataforma, na sua conta de fotógrafo.

## Como funciona

1. **Importar** — ligue a câmera no celular com cabo USB‑OTG. O app abre sozinho e copia as fotos JPEG novas (as que já vieram antes são puladas). Funciona com câmeras que falam PTP/MTP: Canon, Nikon, Sony, Fujifilm, Olympus/OM, Panasonic.
2. **Editar** — escolha um preset e toque em *Aplicar preset*. Sem seleção, aplica em todas; toque no círculo do canto de cada miniatura para escolher só algumas. A data/hora EXIF é preservada (a plataforma usa isso para ordenar as fotos).
3. **Enviar** — *Enviar para Foco Radical* abre o site dentro do app. Faça login uma vez (fica salvo), vá até a tela de upload do evento e toque no botão de escolher arquivos: o app oferece anexar as fotos editadas automaticamente, em lotes de 50 ou todas de uma vez.

## Ver em tela cheia

- Na grade, **toque na foto** para abrir em tela cheia. Pinça ou toque duplo amplia; deslize para os lados para passar as fotos; toque simples esconde os botões.
- Em fotos já editadas, o botão **Ver original** alterna entre a editada e a original.
- No editor de preset, toque na prévia (ou em **⛶ Tela cheia**) para ver o preset aplicado em alta resolução.

## Lotes e exclusão

- **Selecionar lote**: escolha *Lote 1, 2, 3…* (pelo tamanho de lote definido, padrão 50), *Próximas N sem preset* ou um *intervalo* (ex.: fotos 120 a 180). Cada miniatura mostra seu número.
- Com a seleção feita, **Aplicar preset**, **Excluir** e **Enviar** agem só nas fotos selecionadas.
- **Excluir uma foto**: segure a foto e escolha *Excluir esta foto*. **Excluir várias ou todas**: selecione (círculo de cada foto, *Sel. todas* ou *Selecionar lote*) e toque em **Excluir**. Sempre pede confirmação e não apaga nada do cartão da câmera.
- O tamanho do lote também define os lotes ao anexar fotos na Foco Radical.

## Presets

- Já vem com 6 presets prontos (Esporte Vivo, Corrida Manhã, Trilha/MTB, Sol forte, P&B…).
- **Editar**: exposição, contraste, realces, sombras, textura, desembaçar, vibração, saturação, temperatura, tint, fade, vinheta e **calibração** (matiz e saturação do vermelho, verde e azul primários), com prévia ao vivo. Segure a imagem para ver o antes; toque para tela cheia.
- **Importar do Lightroom**: botão *Lightroom* no editor lê arquivos `.xmp` ou `.lrtemplate`. A conversão é aproximada (o motor de cor do Lightroom é outro), então confira na prévia e ajuste antes de salvar.
- Segurar uma foto abre um menu: *Ver em tela cheia*, *Selecionar*, *Usar no editor de preset* ou *Excluir esta foto*.

## Ajustes

- **Lado maior (px)**: padrão 4000. Use 0 para manter o tamanho original (envio mais lento no 4G).
- **Qualidade JPEG**: padrão 90.
- **Cópia na galeria**: salva as editadas em `Pictures/ClickEnvio` (Android 10+), útil se quiser subir por outro caminho.
- **Importar automaticamente ao plugar a câmera**.

## Como gerar o APK

**Opção A — GitHub (sem instalar nada):** a cada alteração no repositório, a aba *Actions* roda o workflow *Gerar APK*; ao terminar, baixe o arquivo `ClickEnvio-apk` em *Artifacts*, descompacte e instale o `app-debug.apk` no celular (permita "instalar apps desconhecidos").

**Opção B — Android Studio:** *File › Open* nesta pasta (se pedir, deixe o Android Studio usar o Gradle dele), aguarde a sincronização e clique em *Run* com o celular ligado por USB (depuração USB ativada).

Requisitos: Android 8.0 ou mais novo, com suporte a USB Host/OTG (quase todos os celulares atuais).

## Problemas comuns

| Sintoma | O que fazer |
|---|---|
| "Nenhuma câmera encontrada" | Ligue a câmera **depois** de plugar o cabo. No menu da câmera, deixe a conexão USB em PTP/MTP (não "Mass Storage" nem "PC Remote"). Teste outro adaptador OTG. |
| "A câmera não respondeu" | O Android às vezes abre a câmera no app *Arquivos*. Feche esse app, desplugue e plugue de novo, e escolha ClickEnvio quando o Android perguntar qual app abrir. |
| Só fotos RAW na câmera | O app importa JPEG. Configure a câmera para RAW+JPEG ou só JPEG. |
| Tela da Foco Radical cortada | Toque em **Modo PC**: o site abre na versão de computador já reduzida para caber na tela (o app lembra a escolha). Se algo ainda ficar fora, toque em **Ajustar à tela** e use o gesto de pinça para ampliar. |
| O site não abre a escolha de arquivos | Alguns uploaders só funcionam no modo PC; ative e tente de novo. |

## Estrutura do código

```
app/src/main/java/com/clickenvio/app/
  MainActivity.kt          tela principal: câmera, grade de fotos, aplicar preset
  CameraImporter.kt        leitura da câmera via USB (android.mtp.MtpDevice)
  PhotoStore.kt            pastas, ajustes e processamento das imagens + EXIF
  Preset.kt                modelo de preset, renderização e importação do Lightroom
  PresetEditorActivity.kt  editor de preset com prévia
  UploadActivity.kt        site da Foco Radical em WebView + anexar fotos
```
