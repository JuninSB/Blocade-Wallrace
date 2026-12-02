# Análise de integração com Blocade

O APK extraído contém bytecode Hermes v99. A análise identificou estes pontos no bundle desta versão:

- `useOnlineGame` (27129) prepara o estado da partida e a callback de envio.
- A callback 38692 aplica a jogada otimista e chama `submitMove` com a revisão da partida, o movimento e um identificador de cliente.
- O efeito 38693 acompanha condições de turno e trata pré-jogadas usando a mesma callback.
- `chooseBotAction` (20480) é um seletor de jogadas do próprio aplicativo. A engine Wallrace é independente.

O patch da função 38693 mantém a rotina de pré-jogada e consulta a bridge durante
o turno local. A bridge converte posições e paredes, chama a sessão nativa e
retorna uma ação. Antes de chamar 38692, o código confere a posição, o turno, o
estado pendente e o ciclo de vida do efeito. A análise isolada, a bridge e o
JavaScript de referência foram testados. A rotina modificada também passou em um
fixture executado no runtime Hermes v99. Ele confirmou o funcionamento do auto
na partida exibida pelo APK instalado.
