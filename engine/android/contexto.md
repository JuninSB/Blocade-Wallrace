# Wallrace Lab

O APK de teste ARM64 usa a engine C++20 da Wallrace. O pacote Android separado é `org.wallrace.lab`. A interface usa fundo escuro, texto claro, destaque verde para o estado e um tabuleiro monoespaçado. O botão **Autoplay · lado B** alterna as respostas automáticas de B.

Digite `e2` e toque em **Enviar**. Com autoplay ativo, o simulador confirma a jogada de A e depois a resposta de B. **Analisar** mostra uma sugestão sem alterar a posição. **Reiniciar** volta ao tabuleiro inicial. Para jogar paredes, use a notação do [projeto da engine](../README.md).

O APK não pede permissão de internet. Um processo local separado mantém o estado autoritativo, recebe comandos por entrada padrão e devolve o estado e a revisão atual. Ele valida jogadas manuais e automáticas pela mesma rotina. O protocolo é próprio do laboratório e não replica o servidor do Blocade. A lógica de jogo usa as regras verificadas na análise do APK original.

## Build e testes

- `wallrace-lab-arm64.apk` é uma build assinada de teste para `arm64-v8a`.
- `build.sh` usa JDK 17, `android.jar` (API 23 ou compatível), D8 via `R8_JAR`, AAPT, zipalign e apksigner. Informe `JAVA_HOME`, `ANDROID_JAR`, `R8_JAR` e `APKSIGNER_JAR`. Use `CXX` com o compilador do NDK `aarch64-linux-android23-clang++` ou aponte `SESSION_BINARY` para o executável Android ARM64 compilado com libc++ estática.
- `LAB_KEYSTORE` aponta para uma chave de teste local reutilizável para atualizações.
- `node test-session.cjs /caminho/libwallrace-session.so` valida o protocolo no Linux ARM64. Cobre jogada válida, jogada ilegal, revisão antiga, sugestão sem mutação, parede, cruzamento e reinício.

## Build Blocade · Wallrace

O botão **Perfil** seleciona e salva Low (profundidade máxima 6, alvo de 450 ms),
Medium (8, 2,5 s), High (12, 5 s) ou Extra High (12, 10 s). A busca retorna a melhor jogada da última
profundidade concluída; o tempo é um alvo, pois a avaliação de posições pode
ultrapassá-lo. A busca não garante a melhor jogada matemática. Alterar o perfil
descarta o resultado de uma análise anterior ainda em andamento.

A ponte observa as posições e paredes presentes e, quando confirma que a jogada
de peão sugerida foi seguida de uma jogada do adversário sem alteração de paredes,
informa à busca a casa anterior. Em empate de avaliação, a busca favorece avanço
e evita o retorno imediato. Isso não reconstrói o histórico completo da partida.
Quando ambos os jogadores ficam sem paredes, a engine tenta resolver as posições
de peões por análise retrógrada, dentro do mesmo orçamento; ciclos não resolvidos
voltam à busca normal.

`simulate.cjs` executa dez partidas simultâneas entre dois executáveis de sessão,
alternando os lados em cinco aberturas, com profundidade máxima 8 e alvo de 2,5 s.
O arquivo `resultados-simulacoes-medium.json` contém uma execução local; cada
partida para após quatro ocorrências da mesma posição ou 200 jogadas e registra
esse encerramento sem assumir que seja uma regra do jogo.

Durante a vez adversária, a ponte prevê uma jogada e aprofunda a resposta por
até 120 segundos, transmitindo cada profundidade concluída. Ao receber a posição
real, ela só reaproveita a busca se peões, paredes, reservas e turno coincidirem;
se não coincidirem ou ainda não houver resultado, inicia a busca normal. Quando
acerta, a busca pode continuar durante o tempo do perfil na própria vez. Ela é
cancelada ao desligar o Auto, trocar de perfil, encerrar a atividade ou parar de
receber atualizações. O histórico completo da partida não é fornecido à ponte.

## Revisão de partidas

O botão **Histórico** lista as partidas observadas por esta versão, inclusive com
o Auto desligado. Selecione uma partida e copie o JSONL para um arquivo. Cada
registro contém posições, sugestões do Auto quando disponíveis e o resultado
quando ele chega à ponte. Uma partida interrompida pode ficar incompleta.

Em um Linux com C++20 e Node.js, a partir da raiz do projeto:

```sh
c++ -std=c++20 -O2 engine/engine.cpp engine/android/session.cpp -o wallrace-session
node engine/android/review-match.cjs ./wallrace-session partida.jsonl 2500
```

O relatório distingue o lance inferido entre posições adjacentes da sugestão
registrada e da recomendação da nova busca. Lacunas que impedem inferir o lance
aparecem como `null`. Uma divergência é uma posição para investigar, sem
atribuir automaticamente um erro ou ajustar os pesos da engine.

`engine/android/blocade/build.sh` recebe um diretório com a base e os splits da mesma
versão e o caminho de saída. Requer JDK 17, o compilador ARM64 do NDK em `CXX`,
`ANDROID_JAR`, `R8_JAR`, `APKSIGNER_JAR`, `APKEDITOR_JAR` (1.4.9),
`HERMES_DECOMP` (0.2.2), `BLOCADE_KEYSTORE`, `BLOCADE_KEY_ALIAS` e
`BLOCADE_KEY_PASS`. `UNZIP_BIN` e `ZIPALIGN` podem apontar para as ferramentas locais.
O script compila `engine.cpp` e `android/session.cpp` com C++20, libc++ estática e
alinhamento de página de 16 KiB, e valida o executável antes do empacotamento.

Na raiz do projeto, com `CXX` apontando para `aarch64-linux-android23-clang++`
do NDK e as variáveis acima definidas:

```bash
bash engine/android/blocade/build.sh /caminho/para/splits Blocade-Wallrace.apk
```

A edição usa o pacote `com.francis.blocade.wallrace`. O botão **Auto** controla a
análise no tabuleiro da partida. O patch é limitado pelo SHA-256 do bundle da versão
3.9.0, e a bridge usa o protocolo `snapshot` em um servidor local no processo do app.
O controle inicia desligado e desliga quando a atividade perde o foco.
As atualizações Expo estão desativadas nesta edição para que o bundle integrado
seja carregado em cada inicialização.

## Verificação em andamento

- A sessão nativa importa posições com peões, reservas e paredes. Os testes da
  sessão e da bridge passaram no ambiente Linux ARM64, incluindo parede e falha.
- O teste JavaScript cobre posição alterada, análise em andamento e limpeza ao
  sair. `blocade/tests/test-hermes.cjs` passou na VM Hermes v99 compilada para
  Linux ARM64, usando o bytecode do efeito adaptado a uma partida simulada.
- O APK `Blocade-Wallrace-fix.apk` foi instalado no Android. Ele confirmou o
  funcionamento do auto em partida. A assinatura e o SHA-256 do APK instalado
  foram conferidos com o arquivo entregue.
