# Magical Athlete - Arquitetura multiplayer offline autoritativa

## Objetivo

O celular Host é a única autoridade da partida. Ele mantém o estado oficial, valida todos os comandos e publica snapshots/eventos para todos os clientes conectados. Não existe dependência de internet, nuvem ou servidor externo durante uma partida.

## Topologia

- Host Android: executa `HostForegroundService` e `EmbeddedGameServer` na porta TCP 8080, escutando em `0.0.0.0`.
- Clientes Android: abrem WebSocket para o IP local do Host.
- Transporte primário: Wi-Fi Direct.
- Transporte alternativo planejado: hotspot local do Host (ou outra WLAN sem internet), com o mesmo WebSocket e o mesmo protocolo.
- Internet não é necessária. Uma rede local continua sendo necessária para transportar os pacotes.

## Regras de autoridade

1. Cliente envia um comando, nunca um resultado final.
2. Servidor valida identidade, fase, turno, permissões e parâmetros.
3. Servidor modifica o estado oficial.
4. Servidor publica o novo snapshot a todos os participantes.
5. Animações são notificações visuais do resultado já decidido pelo servidor.
6. Reconexão deve recuperar o snapshot atual, sem reaplicar comandos antigos.

## Protocolo

- `REGISTER_PLAYER`: registra a conexão.
- Comandos de jogo existentes: `START_GAME`, `DRAFT_PICK`, `SELECT_LINEUP`, `ROLL_DICE`, `PROMPT_RESPONSE`, `NEXT_RACE`, `ABORT_GAME`.
- `PUBLIC_STATE`: snapshot público autoritativo.
- `PLAYER_STATE`: estado privado do jogador.
- `BOARD_ANIMATION`: instrução de animação para as telas.
- `SERVER_ERROR`: rejeição explicada pelo servidor.

Cada `PUBLIC_STATE` contém `stateVersion`, um contador monotônico gerado pelo Host. Clientes ignoram snapshots com versão inferior à última versão aplicada. Esse contador não substitui o snapshot: ele permite detectar atualização antiga e dá base para implementar recuperação de lacunas.

## Transporte e compatibilidade

Wi-Fi Direct não é sinônimo de internet. É uma rede local ponto a ponto. O hotspot também cria uma rede local sem precisar de internet. O aplicativo deve manter a camada WebSocket independente do mecanismo que forneceu o IP local.

O manifesto marca Wi-Fi Direct como recurso opcional para que aparelhos sem suporte P2P não sejam impedidos de instalar o aplicativo. Isso não significa que o fluxo de hotspot já esteja implementado: o fallback exige uma etapa de interface e descoberta/endereço do Host, além de validação em aparelhos reais.

## Ciclo de vida e falhas

- O Host mantém o servidor em serviço foreground durante a partida.
- Se o WebSocket de um jogador cair, o servidor remove a conexão e o registro do jogador conforme a política atual do jogo.
- Se o Host sair, a partida fica indisponível; não há eleição automática de novo servidor nesta versão.
- A versão de snapshot é reiniciada quando uma nova instância do servidor é criada.
- Não se deve permitir que clientes continuem simulando resultados localmente enquanto desconectados.

## Próximas etapas

1. Confirmar compilação do branch.
2. Separar descoberta/conexão (Wi-Fi Direct e hotspot) do repositório WebSocket.
3. Implementar fluxo de hotspot com instruções claras e entrada/compartilhamento do IP do Host.
4. Melhorar reconexão com snapshot inicial e tratamento de lacunas de versão.
5. Testar em dispositivos de fabricantes diferentes, sem internet e com internet desligada.
6. Testar simultaneidade: movimento, poderes, draft, animações e desconexão de participante.

## Critério de aceite

Com dois ou mais celulares na mesma rede local sem acesso à internet, o Host deve ser o único aparelho que altera o estado oficial. Todos os clientes devem convergir para o mesmo `stateVersion` e o mesmo estado público após cada comando aceito.
