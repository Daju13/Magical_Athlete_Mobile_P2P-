# Vídeo de abertura

O aplicativo já está preparado para reproduzir automaticamente um vídeo local antes da tela inicial.

## Arquivo esperado

Coloque o vídeo neste caminho, mantendo exatamente o nome:

`app/src/main/res/raw/intro.mp4`

O arquivo ainda não está incluído no repositório. Enquanto ele não existir, o aplicativo ignora a abertura e inicia normalmente.

## Especificações recomendadas

- Contêiner: MP4
- Vídeo: H.264/AVC
- Áudio: AAC
- Proporção: 16:9 (paisagem)
- Resolução: 1920 × 1080 ou 1280 × 720
- Duração sugerida: 5 a 12 segundos
- Tamanho sugerido: 3 a 8 MB

A reprodução é local, sem internet. A abertura ocupa a tela em modo paisagem, não exibe controles de reprodução e oferece o botão **PULAR**. Ao terminar ou ser pulado, a tela normal do aplicativo é exibida.

O vídeo será reproduzido em cada inicialização completa do aplicativo. Ao minimizar o app, a reprodução é pausada e pode continuar quando ele voltar ao primeiro plano.
