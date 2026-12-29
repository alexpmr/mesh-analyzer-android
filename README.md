# PT2VHF Mesh Analyzer para Android

Versão para celular do PT2VHF Mesh Analyzer, o programa para PC que acompanha redes Meshtastic®. O app se conecta por Bluetooth ou cabo USB a um rádio Meshtastic, ou MeshCore, e mostra os nós da rede, os enlaces no mapa, o tráfego ao vivo e as mensagens, que também dá para enviar. Traz ainda tudo o que o PT2VHF Mesh Mapper faz: cada pacote ouvido por LoRa vira um ponto de cobertura no lugar onde o celular estava.

Nós, posições, enlaces, tráfego e mensagens ficam só no celular. No primeiro uso, o app explica o que coleta e pede o aceite. Depois, a menos que você desligue o envio em Configurações, só as medições de cobertura vão para o mapa público em [pt2vhf.com/meshmapper](https://www.pt2vhf.com/meshmapper): local, hora, RSSI, SNR, preset, saltos, se a rede ouviu o seu rádio ali e um código aleatório da instalação. O envio leva `"client":"mesh-android"`, e o site grava a versão do app como `android:0.1`, para separar estas medições das do Mesh Mapper no mesmo banco.

## Nós, enlaces, tráfego e mensagens

- **Mapa**: os nós que informam a posição, com o desenho da função de cada um, como na versão para PC, e os enlaces entre eles. O anel verde é de quem foi ouvido nas últimas 2 horas, o laranja de quem foi ouvido antes, e o azul do seu rádio. O botão de camadas, ou Configurações > Mapa, escolhe o que aparece: enlaces, pontos marcados, rotas e gargalos, tráfego animado, cobertura, relevo com corte, radar de chuva e o período, que vem em "Todo o período". Tudo vem ligado, menos o radar e o relevo. O tráfego animado pulsa em quem enviou, azul pelo rádio e roxo pela internet, e um ponto corre pelos trechos que o app sabe que o pacote percorreu.
- **Nós**: uma tabela com todos os que o rádio conhece, com busca, só os online ou todos, as colunas que você escolher e a ordem por qualquer uma delas. A estrela marca os favoritos, os mesmos da lista do rádio. Ao lado do modelo há um desenho do tipo de aparelho: placa, portátil, com teclado, relógio, estação, solar e outros. É um desenho por tipo, não uma foto; quando o modelo não é conhecido, ou no MeshCore, que não o informa, aparece um desenho neutro. Tocar em um nó mostra os detalhes, os enlaces, o apelido, o botão para escrever a ele, os gráficos, a análise de enlace e os pedidos de rota, telemetria, posição e dados do nó. Um toque longo, na tabela ou no mapa, abre um menu com o apelido, favoritar, mensagem, ver no mapa os pedidos e apagar o nó. "Selecionar vários" apaga em bloco. Apagar também do rádio vem marcado; sem ele conectado, a remoção fica para a próxima conexão, e um nó que voltar a transmitir reaparece. "Repetidores" mostra em quantas das horas em que o app recebeu pacotes cada repetidor deu sinal de vida, a bateria e as rotas que passam por ele.
- **Mensagens**: todos os canais ligados no rádio, mesmo vazios, com um cadeado nos que têm chave própria, e as conversas particulares, com os favoritos primeiro, busca e aviso do Android quando chega uma nova. Cada mensagem enviada mostra ◷ enquanto sai, ✓ quando o rádio a aceitou e ✓✓ quando outro nó a repetiu ou o destinatário confirmou; nenhum deles quer dizer lida. Um toque longo reage com um emoji, responde, copia, reenvia e mostra os detalhes da entrega. Uma mensagem particular que não chega vai de novo quando o nó é ouvido ou depois de 2, 5, 15 e 45 minutos, 2, 4 e 8 horas, até 8 envios ou 24 horas com o rádio conectado, esperando se o canal estiver ocupado. O envio por ter ouvido o nó não gasta os 8. Em um canal Meshtastic, a mensagem que ninguém repetiu vai de novo por até 6 horas, com o mesmo número de pacote, para quem já a recebeu não a ver duas vezes. O tempo sem o rádio ou com o app fechado não conta, até 3 dias, e dá para escrever sem ele. A conversa diz por que uma mensagem está esperando, e uma notificação avisa se você desconecta com mensagens por sair. Ao conectar, o app recebe também as mensagens que o rádio guardou. As reações ficam embaixo da mensagem, e tocar nelas mostra de quem são. Uma reação que não chega não vai de novo sozinha. A resposta automática a "teste", em Configurações > Mensagens, vem desligada.
- **Tráfego**: os pacotes que o rádio entrega, com filtro por tipo. O celular guarda os 100.000 mais recentes, ou o limite escolhido em Configurações > Retenções, onde também se define por quantos dias fica cada tipo de dado.

Um enlace vem de um pacote ouvido direto, da lista de vizinhos que um nó informa ou de um traceroute. O que passou por MQTT aparece marcado, pode ser escondido e nunca conta como cobertura.

## Perguntar a um nó

Nos detalhes de um nó, "Rota" faz um traceroute e mostra a ida e a volta, nó por nó, com o SNR de cada salto na cor da qualidade, e "Ver no mapa" destaca só aquela rota: ida contínua, volta tracejada. Um nó sem posição fica fora do mapa e os vizinhos dele não são ligados. "Telemetria" pede bateria, tensão e uso do canal, "Posição" pede onde ele está e "Dados do nó" pede nome, rádio e função. Um pedido por vez, com 30 segundos entre rotas e 10 entre os outros. Só conta como resposta o pacote que cita o pedido; depois de um minuto aparece "Sem resposta", e uma resposta atrasada ainda entra. O pedido de posição vai vazio, sem a sua. A resposta também atualiza o nó, o tráfego e os enlaces. Precisa do rádio só para o app, com "Só cobertura" desligado.

O app também pode perguntar sozinho, se você ligar em Configurações > Nós, depois de um aviso: "Pedir o que falta automaticamente" completa os nós ouvidos nas últimas 24 horas, e "Verificar quem ficou em silêncio" confere os calados há mais de 2 horas e até 3 dias. Vai no máximo uma pergunta por minuto e 24 por hora, somando as duas, metade para a presença, e nenhuma com o canal acima de 25% de uso ou o rádio transmitindo mais de 7% do tempo. São as regras da versão para PC. Um nó que deixa de responder duas vezes aparece apagado no mapa.

## Gráficos e avisos

"Gráficos", nos detalhes de um nó, mostra bateria, tensão, SNR e uso do canal em 24 horas, 7 ou 30 dias, a partir dos pacotes guardados. O SNR só conta quando o rádio ouviu o nó direto.

Os avisos da rede, em Configurações > Notificações, contam de um favorito calado, de bateria baixa, de canal congestionado e de quando citam o seu nome. Cada problema avisa uma vez, até se resolver, e só com o rádio conectado.

## Ferramentas: enlace, melhor lugar e relevo

O botão "Ferramentas", sobre o mapa, traz três recursos da versão para PC, com as mesmas contas:

- **Análise de enlace** estima se um sinal vai de um ponto A a um ponto B: relevo com a curvatura da Terra, zona de Fresnel, sinal, folga, azimute e a altura de antena que livraria 60% da zona. Cada ponta é um nó, este celular, um toque no mapa ou coordenadas digitadas, e pode ser arrastada. Altura, ganho, cabo, potência, frequência e predefinição podem ser mudados, e uma lista de aparelhos preenche potência e ganho. Se uma ponta é o seu rádio, mostra também o que ele já recebeu direto da outra. O resultado pode ser salvo em PDF. Nos detalhes de um nó, abre com as duas pontas preenchidas.
- **Melhor lugar para um nó** procura os pontos mais altos dentro de uma área desenhada no mapa, de até 5.000 km², e os numera, um por morro. Avisa quando o ponto fica na borda, onde o terreno pode continuar subindo.
- **Relevo com corte** pinta só o terreno acima da altitude escolhida no controle ao pé do mapa. Máximo, cor e opacidade ficam em Configurações > Mapa.

Árvores e prédios não entram nas contas. O relevo vem dos [blocos Terrarium](https://registry.opendata.aws/terrain-tiles/) (AWS Open Data), baixados só ao usar um desses recursos. A Amazon recebe a região consultada e o endereço de internet do celular. Os blocos ficam no celular, até 150 MB, e servem sem internet. Se eles não vierem, a análise de enlace consulta o [Open-Meteo](https://open-meteo.com/), que recebe as coordenadas do caminho.

## Descobrir quem ouve o rádio

O botão do mapa com ondas pergunta quem ouve o seu rádio direto. No Meshtastic é um traceroute para todos com `hop_limit` 0; no MeshCore, o pedido de descoberta, a que só os repetidores respondem. Quem responde aparece em uma lista, com o SNR na ida e na volta, e ligado ao seu ponto no mapa. Cada resposta também vale como cobertura do lugar. Há 30 segundos entre uma procura e outra. Um toque longo anuncia o rádio a toda a rede, no máximo a cada 10 minutos.

## Configurar o rádio

Configurações > Configurar o rádio lê os ajustes do rádio conectado, por grupo, e grava de uma vez o que mudou, depois de mostrar a lista e avisar do que pode tirar o rádio da rede ou cortar a conexão. O rádio pode reiniciar: o app espera, lê de novo e diz o que ficou e o que não ficou gravado. Senhas e chaves não aparecem, só podem ser trocadas. Ficam de fora as chaves de segurança, o modo gerenciado e as listas de pinos remotos.

"Configurações prontas" preenche os ajustes de uma vez e mostra a lista antes de gravar: "Comigo", "Base em casa" e "Perto da minha base", para Meshtastic na região ANZ com LongFast, e a rede brasileira do MeshCore. Nomes, canais, chaves e senhas não mudam. Se o rádio já tem outra região ou outro preset, ele fica como está e o app avisa. A precisão da posição de cada canal aparece como distância.

## Cópia de segurança

Configurações > Cópia de segurança salva em um arquivo `.zip`, sem senha, as conversas, os nós, os apelidos, a cobertura e as configurações. Restaurar troca tudo o que está no app e o reabre. A cópia não liga nada que transmita ou envie dados: isso só você liga.

## Versão nova

Ao abrir, e ao voltar para a tela depois de 12 horas, o app consulta `https://www.pt2vhf.com/update.php?product=meshanalyzer` e avisa se houver versão mais nova no Google Play. Sem internet, tenta de novo até conseguir, e as Configurações mostram o resultado. Uma cópia instalada por APK não é atualizada pelo Play, por causa da assinatura, então nela o aviso explica o que fazer em vez de abrir a loja. O app compara o `play.code` da resposta com o próprio versionCode. Só anuncie uma versão ali depois que os testadores puderem instalá-la. A biblioteca de atualização do Google não é software livre e não combina com a GPL do SDK do Meshtastic.

## Cobertura de todos

Depois do aceite, com o app na tela, o mapa também mostra as áreas do mapa público, atualizadas a cada minuto e em cor mais suave. As deste celular ficam por cima, em cor mais forte. O app pede a `https://www.pt2vhf.com/meshmapper_data.php` só a região visível, arredondada para blocos de cerca de 5 km ou mais, sem medições nem o código da instalação. O site informa para cada área uma faixa de 1 a 4, na mesma escala de cor deste celular, e nunca quantas medições há ali.

## Meu sinal e Minhas estatísticas

Os dois, e o Histórico, abrem pelo botão "Conexão" sobre o mapa. "Meu sinal" mostra a média dos últimos 15 minutos e o sinal de cada hora de hoje. "Minhas estatísticas" soma a área coberta, as recepções e quanto do trajeto teve sinal: o app guarda, só no celular, os quadrados de cerca de 550 m por onde passou com o rádio escutando, e conta os que tiveram alguma recepção.

O ruído de fundo, também em "Meu sinal", é uma estimativa: o RSSI de um pacote soma o sinal e o ruído, e o SNR diz a diferença entre eles. Só entram pacotes com SNR de até 5 dB, porque nos mais fortes o rádio deixa de medir bem essa diferença. Vale a mediana de cada hora. O firmware também mede o ruído, mas só a cada 15 minutos e com um app lendo os pacotes.

## Histórico

Lista as 300 recepções mais recentes; tocar em uma mostra o lugar no mapa. "Exportar CSV" salva todas as medições do celular em um arquivo que você escolhe. Nada disso é enviado.

## Orientação do mapa

O botão com a letra N mantém o norte para cima ou faz o mapa girar no sentido do deslocamento. Parado, o mapa fica na última direção.

## Mapa escuro e sem internet

O mapa segue o tema do celular, ou fica sempre claro ou escuro, em Configurações > Sistema. Em Configurações > Mapa, "Baixar a região da tela" guarda o mapa para funcionar sem internet; com o tema automático, vêm o claro e o escuro. O [OpenFreeMap](https://openfreemap.org/tos/) permite até 3.000 blocos e 50 MB por download, e o app recusa regiões maiores. Um download interrompido pelo fechamento do app é descartado.

## Enquanto conectado

Desligados até você escolher, em Configurações: manter a tela ligada, som ao ouvir a rede (no máximo um a cada 10 segundos) e som ao perder o rádio. O botão Conexão também mostra a precisão do GPS e a bateria do rádio, lida do registro ou da telemetria do próprio rádio.

## Botões sobre o mapa

A engrenagem abre as Configurações. O botão de enquadrar mostra todos os nós do mapa, sem contar a cobertura, e só aparece quando há nós. O de conexão tem um ponto com a cor do estado e abre o estado do rádio, conectar e desconectar, a legenda e as medições. O de posição volta a acompanhar o celular.

## Tela de abertura

Aparece por 5 segundos quando o app abre, ou até o botão Voltar, no estilo do PT2VHF Mesh Mapper: a malha do ícone do app sobre o globo, os símbolos de Mapa, Nós, Mensagens e Tráfego, e a versão com a data. A conexão com o rádio e o mapa já começam por baixo dela. Voltar ao app com o rádio conectado não a mostra.

## Rádios conhecidos

O app guarda os rádios que já conectaram. Ao abrir, conecta ao último usado; se ele não aparecer em 10 segundos, usa o próximo que estiver por perto, inclusive um Meshtastic pareado com o celular e nunca usado aqui, desde que não esteja em uso por outro app. Um rádio escolhido pela primeira vez é tentado sozinho. Um rádio conectado para de se anunciar no Bluetooth, então a lista de escolha junta à busca os que este celular já tem conectados, por qualquer app, ou pareados, mas só se forem reconhecidos como rádio pelo serviço Bluetooth, por já terem funcionado aqui ou, enquanto conectados a outro app, pelo nome. Um rádio MeshCore só entra nessa lista de tentativas depois de escolhido uma vez. A engrenagem sobre o mapa abre as Configurações, onde dá para trocar de rádio, mesmo com um conectado, e esquecer os que não usa mais. O botão Voltar pergunta antes de sair, e sair desconecta o rádio.

## Rádios MeshCore

O app fala com rádios que tenham o firmware Companion do MeshCore, por Bluetooth ou cabo USB. No Bluetooth, o Android pede o PIN: 123456 de fábrica, ou o que aparece na tela do rádio. No cabo não há como saber de antemão qual é o firmware, então na primeira vez o app pergunta ao rádio, o que leva alguns segundos, e depois se lembra.

- **Nós**: os contatos do rádio e quem se anuncia por perto. No mapa têm o fundo roxo, e em Camadas dá para ver só uma das redes. O app conhece cada um pelos quatro primeiros bytes da chave pública.
- **Enlaces e rotas**: cada pacote ouvido traz os repetidores por onde passou, só com o começo da chave de cada um. O app só liga os que consegue identificar sem dúvida.
- **Mensagens**: canais e particulares, com até 160 bytes. Em um canal, o nome do rádio ocupa parte disso. Uma particular vai até 3 vezes seguidas à espera da confirmação, a última por todos os repetidores, e depois segue as mesmas regras de reenvio. Não dá para escrever a repetidores e sensores.
- **Reações**: o MeshCore não tem reações, então elas vão como um texto curto, no formato do app MeshCore One: o emoji e um código que identifica a mensagem. Quem usa um app que não conhece esse formato vê esse texto. Só dá para reagir a mensagens que chegaram depois desta versão do app.
- **Room servers**: a conversa de uma sala pede a senha, que pode ficar em branco. Depois de entrar, as mensagens guardadas nela chegam com o nome de quem escreveu, e cada uma que você enviar pode ter até 151 bytes. O app lembra em quais salas você está e volta a elas ao conectar, mas não guarda a senha. O firmware não responde a uma senha errada, então ela e a falta de alcance dão o mesmo aviso.
- **Administrar**: no menu ou nos detalhes de um repetidor ou room server, entre com a senha para ver o estado e, com a de administrador, mudar os ajustes, anunciar, acertar o relógio, ver os vizinhos, reiniciar ou enviar um comando do firmware. Cada ajuste gravado é lido de novo para conferir. O que pode tirar o nó do ar pede confirmação.
- **Perguntas**: rota e telemetria. A rota até um repetidor traz o SNR de cada salto; até os outros nós, só o caminho. O app não faz perguntas sozinho a nós MeshCore.
- **Cobertura**: conta cada pacote ouvido, mas fica só no celular, porque o mapa público é da rede Meshtastic. O modo ativo não funciona, pois depende do registro do Meshtastic.
- **Configurar o rádio**: muda o nome, a frequência e os outros ajustes de LoRa, os canais, a posição, o PIN do Bluetooth e quem pode pedir telemetria, com a mesma conferência depois de gravar. Traz também os botões para o rádio se anunciar e reiniciar. O PIN novo só vale depois de reiniciar. Um canal com nome começado por # tem a chave tirada do nome. Ao conectar, o app acerta o relógio do rádio.

O rádio atende um app por vez, também em "Só cobertura", em que as mensagens ficam guardadas nele para o app do MeshCore.

## Uso junto com o app oficial

O rádio entrega cada pacote a um app só. Para receber nós e mensagens, este app precisa do rádio só para ele, com o app oficial desconectado. Se o rádio estiver ocupado e o app Meshtastic estiver instalado, o aviso traz um botão que abre a tela dele no Android, onde você pode tocar em "Forçar parada", porque o Android não deixa um app fechar outro. Na volta, a conexão é automática.

Com "Só cobertura" ligado em Configurações, os dois podem ficar conectados por Bluetooth: este app escuta só o registro de depuração do rádio, que vai para todos os apps conectados e traz RSSI e SNR de cada pacote ouvido. Nesse modo:

- Na primeira vez com cada rádio, com o app oficial desconectado, ele lê o número do nó e o preset LoRa e liga `security.debug_log_api_enabled`. O rádio reinicia uma vez.
- Depois disso, nunca lê `fromradio`, então os dois podem ficar conectados. Só escreve em `toradio` no modo ativo, para mandar o sinal de teste.
- Quando o preset LoRa muda com o app conectado, ele percebe pelo registro. Se mudar com o app fechado, escolha o rádio de novo em "Procurar outro rádio", nas Configurações, com o app oficial desconectado.
- Se o rádio recusar a opção ou passar 2 minutos sem mandar o registro (firmware compilado com `DEBUG_MUTE`, por exemplo), o app lê os pacotes direto e precisa do rádio só para ele.

## Modo ativo

Liga depois do aceite de um aviso próprio, na primeira abertura; quem recusa, ou muda de ideia, usa Configurações > Mapeamento. O rádio transmite uma telemetria vazia (`TELEMETRY_APP`, só com a hora) para todos, no canal principal, com `hop_limit` 1. Quem a ouve a repete uma vez, e ouvir essa repetição prova que o rádio foi ouvido ali: o mapa marca o lugar com um ponto branco. A falta de repetição não prova nada, por isso não marca nada.

- Um traceroute para todos com `hop_limit` 0 não seria repetido, mas cada vizinho responderia, e até o firmware 2.7 as respostas saem com o limite de saltos padrão e correm pela rede.
- No máximo um sinal a cada 30 segundos, e 100 vezes o tempo que o rádio levou para transmitir o anterior, para ficar abaixo de 1% do tempo nos presets lentos.
- Só depois de andar 100 m. Cada passagem testa de novo, para confirmar a cobertura: no mesmo quadrado de cerca de 220 m, só 10 minutos depois do último teste e depois de se afastar 500 m.
- Espera quando o canal esteve ocupado em 25% ou mais do último minuto, somando os tempos que o rádio escreve no registro. Os limites do próprio firmware continuam valendo.
- Precisa do registro do rádio. Um teste sem resposta não é guardado. A repetição ouvida é uma recepção como as outras e vai ao mapa público como sinal repetido e, com "Contar onde a rede me ouviu" ligado, com o ponto branco.

## Beacon automático

Depois do mesmo aceite, o rádio transmite um sinal curto após 15 minutos sem outro sinal do app, também parado. Quem já usava o modo ativo é perguntado antes. No Meshtastic é o sinal de teste do modo ativo; no MeshCore, o anúncio aos vizinhos. O intervalo vai de 5 a 60 minutos, em Configurações > Mapeamento, e o beacon perde a vez com o canal ocupado. Não transmite em áreas privadas.

## Áreas privadas

Círculos criados em Configurações, no centro do mapa. Dentro deles o app não grava recepções nem trajeto, não envia cobertura e não transmite sinais de teste nem o beacon. Nós, tráfego e mensagens continuam chegando. O lugar das áreas fica só no celular.

## Cabo USB

Com um adaptador OTG, o app usa o rádio assim que ele é ligado no cabo, sem precisar escolher, e o Android pede autorização. Enquanto um app usa o cabo, e por até 15 minutos depois, o firmware do ESP32 mantém o Bluetooth do rádio desligado. O cabo leva o registro e os pacotes; o registro é usado quando existe. O acesso às portas seriais vem da [usb-serial-for-android](https://github.com/mik3y/usb-serial-for-android) 3.12.0 (MIT), copiada sem mudanças em `usbserial`, porque ela só é publicada no JitPack.

## O que conta como cobertura

- Pacotes ouvidos por LoRa nos últimos 30 segundos. Ficam de fora os que vieram por MQTT, os do próprio rádio e os 15 segundos logo após a conexão, quando o rádio entrega o que tinha guardado. Quando um pacote não é marcado, a tela mostra o motivo.
- Também contam os pacotes que um vizinho repetiu por rádio, porque o rádio ouviu o vizinho. O que passou por MQTT em algum ponto do caminho fica de fora, mesmo repetido por rádio.
- Cada leitura leva o preset LoRa do rádio, para o mapa não misturar redes que não se ouvem, e quantas vezes o pacote foi repetido, quando dá para saber.
- Posição de GPS com até 15 segundos e precisão de 50 m ou melhor.
- O mapa de calor junta as medições, uma para cada trecho de cerca de 55 m, em manchas que passam do lugar medido e não indicam o alcance do rádio. A cor funciona como em um radar de chuva: do verde, onde a cobertura foi confirmada poucas vezes, ao vermelho, onde foi confirmada mais vezes e com sinal melhor. Vale o número de passagens pelo lugar, até 5, vezes a qualidade média do sinal: a folga do SNR sobre o mínimo que o rádio decodifica com o preset em uso, fraca abaixo de 5 dB, média de 5 a 12 dB e forte a partir de 12 dB. Uma passagem dura até o celular se afastar 500 m, então ficar parado não aumenta a cor. Um lugar sem cor não prova falta de cobertura. "Cores para daltônicos", em Configurações, usa um azul só, do claro ao escuro.
- "Como mostrar o mapeamento", em Configurações > Mapa ou no botão de camadas, troca o mapa de calor por pontos, com a cor pela qualidade do sinal (verde forte, vermelho fraco, o contrário do mapa de calor), ou pela estimativa do ruído de fundo.

## Radar de chuva

Opcional e desligado de fábrica. As imagens vêm da [RainViewer](https://www.rainviewer.com/), atualizadas a cada 5 minutos, e ela recebe a região que está no mapa.

## Compilar

JDK 17 ou mais novo e Android SDK:

    ./gradlew :app:assembleDebug
    ./gradlew :core:test :app:testDebugUnitTest

Para instalar sem o Google Play, `./gradlew :app:assembleRelease -PsplitApks` gera um APK pequeno para cada tipo de processador.

- `core`: leitura dos pacotes, regras de cobertura, grade do mapa e formato de envio, sem Android.
- `usbserial`: portas seriais por USB, de terceiros.
- `app`: conexão com o rádio, GPS, banco local, envio e tela.

Meshtastic® é marca registrada da Meshtastic LLC. Este app não é afiliado nem endossado pelo projeto Meshtastic.

Alguns recursos foram inspirados no [MeshMapper](https://github.com/MeshMapper), que faz algo parecido para redes MeshCore. Nenhum código dele é usado aqui.

O relevo vem dos Terrain Tiles da Mapzen, hospedados pela AWS, com dados de [várias fontes](https://github.com/tilezen/joerd/blob/master/docs/attribution.md), entre elas SRTM (NASA e USGS), GMTED2010 e ETOPO1. Os desenhos dos aparelhos foram feitos para este app.
