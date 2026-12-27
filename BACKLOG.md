# Backlog — PT2VHF Mesh Analyzer para Android

Issue da v0.1: https://github.com/alexpmr/mesh-analyzer-android/issues/1

## v0.1 — mapa, mensagens e mapeamento de cobertura

No código: nós, enlaces, tráfego e mensagens; mapeamento do PT2VHF Mesh Mapper; envio com `client: "mesh-android"`; tela de abertura no estilo do PT2VHF Mesh Mapper.

Pendente antes de publicar:
- Testar com rádio real: Bluetooth e cabo, NodeDB, receber e enviar em canal e conversa direta, medições no mapa público.
- Site: campo `client` no envio (PR 206 do PT2VHF-Site) publicado antes da primeira versão do app.
- Site: produto do app no `update.php` e no `updates.json`. O app consulta `product=meshanalyzer`; os outros apps Android do site usam `aprs-android` e `sat-android`, então vale decidir o nome antes de criar.
- Site: política de privacidade que cite o Mesh Analyzer (PR 208 do PT2VHF-Site), em `/privacidade-meshanalyzer`, que o app já abre.
- Google Play: a 0.1.0 está no teste interno desde 25/12/2026 (`com.pt2vhf.meshanalyzer`). Falta a ficha do app, necessária para o teste fechado.
- Mapa em OpenGL desde a 0.1.1: conferir a fluidez em celular real.

## 0.4.0

Itens ditados pelo mantenedor em 27/12/2026 e versão pedida no mesmo dia ("gere nova versão android"). No código, PR 17:

- **Aba Mensagens só com quem tem mensagens.** "Nova conversa" lista todos os canais e nós, para começar uma.
- **Engrenagem em todas as telas**: Nós, Mensagens, conversa aberta e Tráfego, além do mapa.
- **Modo ativo e envio ao mapa público ligados por padrão, conforme a escolha da pessoa.** Já era assim: nada é gravado, enviado ou transmitido antes do aceite na primeira abertura, e quem recusou ou desligou continua como escolheu. Mudaram só os botões, que agora dizem **"Ligar (recomendado)"** e **"Aceitar (recomendado)"**. A política de dados do usuário do Google Play pede um toque claro de aceite antes da coleta, o que continua.
- **Rádios ativos em Configurações > Conexões.** A procura começa ao abrir as Configurações e a lista mostra só os rádios ligados: por perto, no cabo ou conectados, já usados ou não. "Procurar outro rádio" recomeça a procura. O Esquecer fica nos já usados, e a conexão automática não mudou.
- **Mensagem longa em blocos**, cortada entre palavras e numerada ("1/3 "), até 9 blocos. Cada bloco tem até 220 bytes no Meshtastic; no MeshCore, o limite da conversa (até 160). Vão em ordem, com 5 segundos entre eles, e cada um segue as novas tentativas de sempre.
- **Toque longo em um nó na aba Mensagens**, na lista e no título da conversa, abre o mesmo menu da aba Nós. Em um canal, está em "Opções do nó", no menu da mensagem.
- **Ping**, nas duas redes: diz se o nó respondeu e em quanto tempo. No Meshtastic, é um pacote curto que pede só a confirmação do nó; no MeshCore, a procura do caminho até ele.
- **Resultado do traceroute em um popup**, com todo o caminho, a espera e a falta de resposta. O ping usa o mesmo popup.

Falta testar com rádio real:
- Ping nas duas redes, a nós diretos e a alguns saltos.
- Mensagem longa em conversa direta e em canal: ordem, ritmo e o que acontece se o rádio cai no meio.
- A lista de Conexões: rádio que liga, desliga ou está em uso por outro app, e a procura com o app já conectado.

## Depois da 0.4.0

Só registro. Itens ditados pelo mantenedor em 27/12/2026:

- **Precisão da posição dos canais em forma amigável**, como no app do Meshtastic, no lugar dos números 0, 15 e 32. Leitura: três opções, "Não enviar", "Aproximada" e "Exata", e na aproximada a distância em metros ou quilômetros (15 = cerca de 729 m, 13 = cerca de 2,9 km). A lista de confirmação antes de gravar também mostra o texto, não o número.
  - Avisar na tela que, com firmware 2.8 ou mais novo, um canal público (sem chave, com a chave padrão ou com chave de um byte) vai no máximo até 15, cerca de 729 m, mesmo com 32 gravado. O app do Meshtastic desliga a opção exata nesses canais e para o controle em 15.
  - O rádio anuncia a posição só no primeiro canal com precisão diferente de "Não enviar". Para a posição exata em um canal próprio, o Principal precisa ficar em "Não enviar"; vale dizer isso na tela.
- **Baixar as mensagens pendentes ao conectar em um nó.** Leitura: trazer para o app o que o rádio guardou enquanto o app estava desconectado. O que o código faz hoje (lido, não reproduzido em teste nem com rádio):
  - **Meshtastic: há um defeito, parte das pendentes pode se perder.** O rádio guarda na memória os últimos pacotes (de 8 a 32, conforme a placa e o firmware) e os entrega logo que termina de mandar os ajustes, antes da lista de nós. O `followMesh`, no `RecorderService.kt`, lê o `client.fromRadio` e descarta o pacote enquanto `client.configBundle` é nulo, o que dura até o fim da lista de nós. O que chega nesse intervalo some, e o rádio não manda de novo. Existe desde a 0.1.0. Correção provável: ler as mensagens do `client.packets`, que segura esses pacotes e os entrega depois de conectar. Conferir também a volta da conexão e não duplicar.
  - **Meshtastic, Store & Forward: falta.** O app não lê esses pacotes nem pede o histórico, quando o próprio nó é o servidor ou quando há um na rede. O SDK já tem `requestLocalHistory` e `requestHistory`. Pela rede, o pedido gasta tempo de ar e não vale no canal público padrão: não fazer sozinho.
  - **MeshCore: já faz.** Ao conectar, depois dos nós e dos canais, o app lê a fila do rádio até o fim. Falta conferir com rádio real.
  - **"Só cobertura"**: no MeshCore as mensagens ficam no rádio; no Meshtastic, são lidas e não são guardadas. Decidir se a tela deve avisar.
- **Baixar também todos os nós que o rádio ouviu, ao conectar.** O que o código faz hoje (lido, não testado com rádio):
  - **Meshtastic: já faz.** A cada conexão, também quando ela volta, o app guarda a lista inteira de nós do rádio, com nome, posição, bateria e quando foi ouvido. Nenhum é descartado. O limite é do rádio, que guarda um número máximo de nós (na maioria das placas, de 100 a 250 no firmware 2.8); o app mantém os que já tinha recebido.
  - **MeshCore: em parte.** O app lê todos os contatos guardados no rádio. Com "Guardar sozinho os nós que se anunciam" desligado, ou com a lista do rádio cheia, um nó ouvido enquanto o app estava fora não fica no rádio e não há como buscá-lo depois. Avisar na tela quando essa opção estiver desligada.
  - **O que faz parecer que faltam nós é a tela, não a leitura.** O mapa mostra só os que têm posição e foram ouvidos no período escolhido (hoje 7 dias por padrão). Nó sem a hora em que foi ouvido também some do mapa, o que acontece quando o rádio não tinha a hora certa. "Todo o período" resolve essas duas partes; conferir que ele inclui os nós sem hora. A aba Nós mostra todos, a não ser com o filtro "Online" ligado. Com "Só cobertura", nenhum nó é lido.
  - A fazer: mostrar, depois de conectar, quantos nós vieram do rádio e quantos deles não têm posição, com atalho para a aba Nós.
- **Mensagem: insistir por mais tempo e tentar mais tarde quando ela não sai.** Pedido: "desistindo muito rápido", "poderia ficar umas horas esperando oportunidade de ser enviada". Visto pelo mantenedor no canal primário do Meshtastic. O que o código faz hoje (app e firmware lidos, não reproduzido com rádio):
  - **Canal Meshtastic, "sem confirmação": é onde desiste cedo demais.** O rádio transmite até 3 vezes e, se não ouve nenhum nó repetir, avisa o app, que para ali, sem nova tentativa. Não quer dizer que ninguém recebeu: um nó pode ter recebido sem repetir, ou a repetição não foi ouvida.
  - **Canal, "não enviada":** o rádio não transmitiu, ou o app não conseguiu entregar a ele. O app já insiste, por até 2 horas; o "não enviada" aparece no fim desse prazo, ou logo quando o erro não tem conserto (texto grande demais, canal que não existe).
  - **Particular:** até 8 envios em 24 horas, mas cada vez que o nó é ouvido conta como um envio, com 5 minutos de descanso. Com um nó ouvido a toda hora, os 8 podem acabar em cerca de 40 minutos. Falta de chave do outro nó encerra na hora, embora a chave possa chegar depois.
  - **Rádio desconectado:** nada é tentado e o prazo continua correndo. Sem rádio também não dá para escrever.
  - A fazer, canal: esperar até 6 horas (proposta), em intervalos crescentes e quando um nó for ouvido direto, só com o canal livre. Parar quando alguém repetir. Mostrar "tentando de novo" e a próxima tentativa, com "Enviar agora" e "Parar", que já existem.
  - **Sem duplicar para quem já recebeu:** reenviar com o mesmo número de pacote. Hoje o app usa um número novo, e quem já recebeu veria a mensagem de novo. Com o mesmo número, o firmware de quem recebeu descarta a cópia, sem mostrar, e um vizinho direto ainda a repete, o que serve de confirmação. Limites:
    - O próprio rádio ignora um número que esteja entre os últimos 20 pacotes recebidos do app (`recentToRadioPacketIds`, em `PhoneAPI.cpp`). É preciso que outros 20 passem antes; consultas do app ao próprio rádio devem servir, sem gastar tempo de ar. Provar com rádio real antes de contar com isso.
    - A memória dos outros nós é por quantidade (no mínimo 100 pacotes), não por tempo, e some ao reiniciar. Depois de horas em rede movimentada, a cópia pode aparecer: reduz muito a duplicação, não a elimina.
  - A fazer, particular: o envio por ter ouvido o nó não gasta os 8, com um limite próprio; falta de chave espera em vez de encerrar.
  - A fazer, rádio desconectado: escrever sem rádio e deixar na fila, para sair ao conectar. O prazo não corre enquanto não há rádio (proposta, com um teto de 24 horas).
  - Reações e respostas automáticas continuam sem insistir. MeshCore em canal: não há confirmação do rádio, só ouvir a repetição; ver à parte se o reenvio com a mesma hora evita a duplicação.
- **Mapeamento mais constante.** Relato do mantenedor em 27/12/2026: andou de carro com o modo ativo ligado, registrou de vez em quando e ficou muitos minutos sem registrar nada. O que o código faz hoje (lido, não reproduzido com rádio):
  - **Causa mais provável: o app só grava em movimento quando ouve algo.** Um ponto nasce de um pacote ouvido ou da repetição de um sinal de teste. Sinal de teste sem resposta não grava nada, e o silêncio só vira ponto cinza com o celular parado por 10 minutos. De carro, uma área sem cobertura fica em branco, igual a uma por onde não se passou.
  - **O modo ativo testa pouco de carro:** no máximo um sinal por minuto e a mais de 100 m do anterior. A 60 km/h, é um teste por quilômetro.
  - **O modo ativo pula lugares já testados:** quadrados de cerca de 220 m onde a rede já ouviu o rádio, em qualquer gravação anterior, não são testados de novo; os sem resposta, só em outra gravação. Refazer um caminho conhecido quase não gera testes.
  - **Outras causas possíveis:** canal com 25% ou mais de uso no último minuto; rádio que não manda o registro interno (MeshCore nunca manda), o que para os testes; GPS pior que 50 m ou parado há mais de 15 s; hora do rádio errada em mais de 30 s, que descarta o pacote como antigo; conexão caída; área privada.
  - **Tela apagada:** há serviço em primeiro plano, de localização e dispositivo conectado, mas o app não segura o processador acordado nem pede para sair da economia de bateria. Alguns celulares podem pausá-lo. Não confirmado.
  - **O mapa mostra só onde houve resposta ou recepção** (decisão do mantenedor em 27/12/2026: "essa cinza não precisa ser mostrado"). Sai do mapa também o cinza de "Nada ouvido", que existe hoje, com o item da legenda, na camada deste celular e na do mapa público.
  - **Não guardar os testes sem resposta** (decisão do mantenedor em 27/12/2026: "não precisa guardar"). Em memória, só durante a gravação, fica o que evita repetir o teste no mesmo lugar e os números do "Modo ativo" na tela.
  - Fora: desenhar o caminho percorrido, proposta anterior que marcaria lugares sem resposta. Os trechos continuam só nas estatísticas.
  - A fazer: em movimento, até um sinal a cada 30 s (proposta), mantendo o descanso de 100 vezes a duração do sinal, que segura o uso em 1% do tempo, e a pausa com canal ocupado. Cada sinal também é repetido pelos vizinhos: medir antes de baixar mais.
  - A fazer: **testar de novo a cada passagem**, mesmo onde a rede já ouviu o rádio, para confirmar a constância da cobertura (pedido do mantenedor em 27/12/2026). Proposta: no mesmo quadrado de 220 m, só depois de 10 minutos do último teste ali e de ter se afastado 500 m, para não repetir com o carro parado nem com o GPS oscilando.
  - A fazer: ao tocar no lugar, mostrar quantas vezes a cobertura foi confirmada ali. Sem "4 de 5", porque os testes sem resposta não são guardados.
  - A fazer: dizer na tela por que não está gravando, e desde quando; oferecer a saída da economia de bateria.
  - Não usar traceroute para isso: o firmware aceita um a cada 30 s, e ele ocupa mais o canal que o sinal de teste.
  - Para confirmar a causa: a linha "Modo ativo: X sinais enviados, Y ouvidos pela rede" da mesma gravação, e se o caminho já tinha sido mapeado antes. Muitos enviados e poucos ouvidos indica falta de resposta; poucos enviados indica limite, canal ocupado ou lugar já testado.
- **Cobertura como mapa de calor no estilo do cliente APRS para PC.** Pedido em 27/12/2026, com imagem: manchas largas, suaves e contínuas ao longo do trajeto, de azul na borda a vermelho no centro.
  - Hoje já há um mapa de calor (`addCoverage`, em `CoverageMap.kt`): cada quadrado de 55 m vira um círculo que se apaga na borda, com a cor pela qualidade do sinal. As manchas são pequenas e, com poucos pontos no trajeto, ficam separadas.
  - O que muda: manchas maiores, sobretudo com o mapa afastado, que se juntam no trajeto, com borda suave. Mancha maior não quer dizer alcance maior: manter o aviso. Trechos sem leitura não são preenchidos entre dois pontos distantes.
  - **Cor (decisão do mantenedor em 27/12/2026):** vermelho onde há mais cobertura confirmada com bom sinal, verde onde há menos. Substitui a cor só pela qualidade. Escala de radar meteorológico, nas palavras dele "vermelho significa mais intensidade, mais denso": verde, amarelo, laranja, vermelho, com a borda se apagando. Com o Radar de chuva ligado, as duas camadas teriam cores parecidas: deixar a chuva mais transparente ou avisar na legenda.
  - **Intensidade (proposta):** passagens confirmadas no lugar, até 5, vezes a qualidade média do sinal (fraco 0,3; médio 0,65; forte 1). Uma passagem com sinal forte fica verde; cinco com sinal forte, vermelho; cinco com sinal fraco, só amarelo-esverdeado. Ajustar com dados reais.
  - **Passagem** é o conjunto das leituras do lugar até o celular se afastar 500 m, para o carro parado não virar vermelho. Nas gravações antigas, que não têm essa marca, conta uma por dia. Vale tanto o pacote ouvido quanto o sinal de teste respondido.
  - **Evitar a leitura contrária:** hoje, em sinal, vermelho quer dizer fraco. Toda a cobertura (este celular e mapa público) usa a escala nova, com a legenda "Menos confirmada" a "Mais confirmada" sempre junto do mapa. Nada ouvido e teste sem resposta não aparecem. Enlaces e força de sinal dos nós mantêm as cores de hoje, com o valor escrito ao lado. Avisar da troca na primeira abertura.
  - Fora: a visão "Constância" e a parte dos testes respondidos. A própria cor já mostra onde a cobertura se confirmou mais vezes.
  - Paleta de daltônicos: uma cor só, do claro ao escuro.
  - **Mapa público, no app e em /meshmapper:** mesmo mapa de calor, pedido no mesmo dia. O servidor já tem o que é preciso e o envio do app não muda; faltam a resposta do servidor, com uma faixa de intensidade, e o texto da política. Registrado no `BACKLOG.md` do site. Fazer o site primeiro: sem o campo novo, o app mostra o mapa público como hoje.
- **Descobrir a rede, com um botão no mapa que envia um beacon.** Pedido em 27/12/2026: "um recurso que faça um discovery na rede e um botão no mapa que ao ser clicado, envia algum tipo de beacon na rede". Leitura: um botão só, porque a pergunta de descoberta já é um beacon. Conferido no código dos firmwares (Meshtastic `master`, 2.7; MeshCore `main`), não testado com rádio.
  - **Hoje:** o app só pergunta a um nó por vez (ping, traceroute, telemetria, posição, dados do nó). No MeshCore já há "Anunciar por perto" e "Anunciar a toda a rede", em Configurar o rádio. No Meshtastic não há anúncio.
  - **Toque no botão, Meshtastic:** traceroute para todos com limite de 0 saltos. Quem ouve direto responde, com a força com que ouviu; os outros não repetem. O firmware aceita um traceroute a cada 30 s e recusa o envio para todos com mais de 0 saltos.
  - **Toque no botão, MeshCore:** pedido de descoberta (`DISCOVER_REQ`, pelo comando 55 do Companion, protocolo 8 ou mais novo). Respondem os repetidores que ouviram direto, com a força com que ouviram, e cada um limita a 4 respostas a cada 2 minutos. Celulares e salas não respondem. Falta o app falar esse comando.
  - **Resultado:** os nós que responderam se destacam no mapa, com linha até o rádio e o sinal de ida e de volta, e uma lista "Ouviram você agora: 3". Cada resposta também confirma a cobertura do lugar, com GPS bom. Sem resposta: "Ninguém respondeu", sem marca no mapa.
  - **Toque longo, "Anunciar à rede":** só avisa que o rádio existe, sem pedir resposta. Meshtastic: dados do nó (nome e chave) no canal principal. MeshCore: o anúncio que já existe, a toda a rede. Não envia a posição do celular.
  - **Intervalo mínimo (proposta):** 30 s entre descobertas e 10 minutos entre anúncios, com contagem no botão. Bloqueado com o canal ocupado e sem rádio.
  - **Não fazer:** no Meshtastic, pedir os dados de todos os nós da rede de uma vez. Todos responderiam juntos, e cada um só responde ao mesmo pedido de novo depois de 12 horas. Para ir além dos vizinhos, perguntar aos poucos, nó a nó, como a "Presença" já faz.
  - Ao fazer: o botão transmite só com o toque da pessoa. Conferir se a política de privacidade cobre a pergunta a todos, com as respostas guardadas no celular.
- **Apagar nós, um a um e em bloco.** Pedido em 27/12/2026. Hoje o app não apaga nós na mão, só pelo prazo de guarda. Conferido no código do app e dos firmwares, não testado com rádio.
  - **Precisa apagar também do rádio**, senão o nó volta na próxima conexão. Meshtastic: `removeNode` do SDK, um por vez. MeshCore: remover o contato, pela chave; falta o comando no app. Sem rádio conectado, apaga no app e deixa a remoção na fila para esse rádio.
  - Não usar a limpeza geral do Meshtastic (`nodeDbReset`): ela apaga tudo e reinicia o rádio.
  - **Um a um:** "Apagar nó" no menu do toque longo. **Em bloco:** "Selecionar" no mesmo menu e na aba Nós, com atalhos: sem ser ouvidos há mais de 30 dias, só pela internet (MQTT), sem nome, todos os que estão na lista filtrada.
  - **Confirmação** com a quantidade e os nomes, e a opção "Apagar também do rádio", marcada. Em bloco, mostrar o andamento, com intervalo entre um e outro, e o que falhou.
  - **Favoritos** ficam fora do bloco, a não ser que a pessoa marque "Incluir favoritos". O próprio nó nunca é apagado.
  - **Mensagens ficam**, com o nome que o nó tinha; "Apagar também as conversas" é outra opção, desmarcada. Mensagem que espera reenvio para o nó é cancelada, com aviso. Saem os enlaces, as rotas e a posição do nó; o apelido sai junto.
  - Avisar na tela: um nó que voltar a transmitir reaparece, e até lá pode não dar para escrever a ele em particular, porque a chave também foi apagada. Para não ver mais um nó, o Meshtastic tem "ignorar": avaliar como opção à parte.
- **Beacon automático a cada X minutos.** Pedido em 27/12/2026.
  - **Ligado por padrão, a cada 15 minutos** (decisão do mantenedor em 27/12/2026). Leitura, igual à do modo ativo: só transmite depois do aceite "O rádio vai transmitir"; quem recusou ou recusar fica com ele desligado e pode ligar em Configurações.
  - O texto desse aviso passa a citar o beacon: transmite a cada 15 minutos, também parado, e como desligar ou mudar o intervalo.
  - **Quem aceitou antes de o beacon existir** vê o aviso novo uma vez, porque aceitou só os sinais em movimento. Até responder, o beacon fica desligado e o modo ativo segue como estava. Recusar o beacon não desliga o modo ativo.
  - **Intervalos (proposta):** 5, 10, 15, 30 e 60 minutos. Mínimo de 5. Com muitos rádios ligados por padrão, espalhar o primeiro envio ao acaso dentro do intervalo, para não transmitirem juntos.
  - **Sinal, Meshtastic:** o mesmo sinal de teste do modo ativo, curto e repetido uma vez pelos vizinhos, que mostra se a rede ouve o rádio. O anúncio de nome fica com o firmware, que já o faz a cada 3 horas e não deixa configurar menos de 1 hora. Descoberta automática não: cada vizinho responderia a cada vez.
  - **Sinal, MeshCore:** "Anunciar por perto", sem repetição pelos repetidores. O celular MeshCore nunca se anuncia sozinho, então aqui ele faz mais falta. Anúncio a toda a rede continua só na mão.
  - **Junto com o modo ativo:** um sinal só. Se o modo ativo, o botão de descoberta ou o próprio beacon transmitiu dentro do intervalo, o relógio recomeça. Em movimento vale o ritmo do modo ativo; parado, o do beacon.
  - Pausa com o canal ocupado e pula a vez, sem acumular. Só funciona com o rádio conectado e o app gravando; mostrar o último e o próximo na tela da conexão.
  - Parado no mesmo lugar, as respostas não aumentam a cor do mapa de calor (regra da passagem). O beacon de teste só existe se o rádio manda o registro interno, como no modo ativo.
  - A política de privacidade fala em sinais "enquanto você se move": incluir o beacon parado.
- **Mapa, Período: adicionar "Todo o período", que passa a ser o padrão.** Hoje há 24 horas, 7 dias (o padrão) e 30 dias, em `MapOptions.kt` e `mapHours`. Leitura: quem já escolheu um período continua com ele; quem nunca mexeu passa para "Todo o período".
  - Vale para nós, enlaces, lugares marcados e rotas, que estão no celular. "Todo" é o que o app ainda guarda.
  - O mapa público não é afetado: o app já o pede sem período, e o limite do servidor (8.000 células por resposta) não muda.
  - Rotas: o app lê no máximo as 2.000 mais recentes, então com muito histórico a opção não traz todas.
  - Com muitos nós, o mapa pode ficar mais lento e cheio: ele não agrupa nós próximos e redesenha tudo quando chega novidade. Medir com milhares de nós antes de lançar. Nós antigos já se distinguem pelo anel laranja.
- **Mapa: tudo ligado por padrão.** Leitura: as camadas de "O que mostrar". Já nascem ligadas todas, menos **Rotas e gargalos**, que passa a ligada, e **Radar de chuva**, que continua desligado por decisão do mantenedor em 27/12/2026 ("Tudo ligado, menos o radar"). Quem já ligou ou desligou uma delas fica como está. Não muda os aceites de envio, de localização e de transmissão.
  - **Radar de chuva:** fica desligado porque, ligado, a RainViewer recebe o endereço IP e a área vista. A política de privacidade já diz que ele vem desligado.
  - **Rotas e gargalos** passa por cima dos enlaces: com muito histórico, e com "Todo o período", o mapa pode ficar carregado. O desenho já para nas 80 rotas mais recentes.
- **Animação dos pacotes como na versão para PC.** O app já tem "Animar o tráfego", ligado por padrão: um anel cresce no nó que enviou o pacote, por 1,2 s, até 18 ao mesmo tempo. No PC (0.7.8, `pulseNewPackets` em `mesh_analyzer/ui.html`) a ideia é a mesma, um pulso no nó de origem, sem linha andando entre os nós, porque o caminho não é conhecido. O que o PC tem e falta aqui:
  - Cor pela origem: azul para rádio, roxo para internet/MQTT. Pulso preenchido, que some aos poucos.
  - Duração escolhida de 1 a 5 s (padrão 2 s) e velocidade de 0,5x a 4x.
  - Linha "Tráfego observado", com o tipo do pacote, de quem e para quem, também quando o nó não tem posição, com a conta desses. Aqui, nó sem posição não mostra nada.
  - No PC a animação pede a camada Nós ligada, e segue os filtros do mapa.
  - **Pacote andando pelas linhas do mapa**, confirmado pelo mantenedor em 27/12/2026 ("Sim, mostrar pacotes animados no mapa"). Recurso novo, que o PC também não tem. Um ponto corre de um nó ao outro, só nos trechos conhecidos, na cor da origem (rádio ou internet):
    - Ouvido direto: do nó que enviou até o rádio conectado.
    - Meshtastic repetido: o pacote traz só o último byte do número de quem o repetiu por último. Com um único nó possível, anima desse nó até o rádio conectado, como provável; com mais de um, não anima. O caminho antes dele não é conhecido: só o pulso na origem.
    - Resposta de traceroute: todos os saltos, em ordem, ida e volta.
    - MeshCore: os pacotes em inundação trazem os repetidores por onde passaram; anima os trechos em que cada um é reconhecido.
    - Internet/MQTT: não tem caminho de rádio, então só o pulso roxo na origem.
    - Trecho com um dos nós sem posição não é desenhado. Nunca ligar com uma linha reta o que não se sabe.
    - Segue "Animar o tráfego", os filtros do mapa e a opção do Android de remover animações. Limitar quantos correm ao mesmo tempo e parar com o app fora da tela, por causa da bateria.
- **Configurar o rádio: configurações prontas**, para não ajustar tudo do zero. Leitura: a pessoa escolhe uma, o app preenche os ajustes, mostra a lista "de X para Y" que já existe, e só grava depois do toque em "Gravar". Proposta, a confirmar com o mantenedor:
  - **Em todas as do Meshtastic:** região ANZ (915 a 928 MHz), confirmada pelo mantenedor em 27/12/2026 ("o padrão que usamos no brasil é o ANZ"), predefinição LongFast, slot de frequência automático, 3 saltos, transmissão ligada, potência máxima permitida (0), fuso horário do celular e repetir "Tudo". Os intervalos de envio voltam aos do firmware (posição 1 h, identificação 3 h). Se o rádio tiver GPS, GPS ligado e "Enviar conforme o movimento" ligado, nas três ("Se tiver gps, deixe o gps ligado, com auto position"). Em rádio que diz "Não tem", o GPS fica como está. Se a posição fixa estiver ligada, mantê-la e avisar.
  - **1. Comigo** (portátil, carro, trilha): função Client.
  - **2. Base em casa** (telhado, sótão, lugar alto): função Client Base, sem economia de energia. Lembrar de favoritar nela os outros nós da pessoa, porque é a eles que ela dá prioridade.
  - **3. Perto da minha base** (dentro de casa, ao lado de um nó melhor): função Client Mute, que não repete pacotes.
  - **MeshCore, uma só, "Rede Brasil":** 923,125 MHz, 62,5 kHz, SF 8, CR 4/8 e nome do repetidor no caminho com 2 bytes, os valores publicados em meshcore.com.br. O papel do rádio vem do firmware. Potência fica como está, porque depende da placa.
  - **Não tocar:** nomes, canais e chaves (inclusive a precisão da posição), chaves de administração, PIN do Bluetooth, Wi-Fi, MQTT, pinos da placa, posição fixa, a marca de radioamador licenciado e o que não estiver na lista.
  - **Região:** se o rádio já tem outra região, como a BR_902 (902 a 907,5 MHz), manter e avisar, porque rádios em regiões diferentes não se ouvem; a pessoa decide se troca para ANZ. O mesmo cuidado vale para a predefinição LongFast.
  - Router e Router Late ficam de fora: a documentação do Meshtastic pede para evitar sem um motivo claro.
  - Fontes, consultadas em 27/12/2026: meshtastic.org/docs/configuration/tips, meshtastic.org/docs/configuration/radio/device, meshbrasil.com/meshtastic-frequencia-brasil.html e o guia de Companion do meshcore.com.br. Conferir de novo ao implementar.

## 0.3.0

Pedido pelo mantenedor em 27/12/2026 ("de acordo. implemente em android e pc"). No código; versão pedida em 27/12/2026 ("suba android"):

- **Mudar os ajustes do rádio MeshCore** pelo app, na mesma tela dos rádios Meshtastic.
- **Entrar em room servers** do MeshCore, ler e escrever. As senhas não são guardadas.
- **Administrar repetidores e room servers** do MeshCore pelo rádio: estado, ajustes, ações e comandos.
- **Reagir às mensagens**, no Meshtastic e no MeshCore. No MeshCore, com o formato do MeshCore One, o mesmo da versão para PC.

Falta testar com rádio real:
- Gravar cada grupo de ajustes em um Companion, inclusive frequência, canais e PIN.
- Entrar em uma sala com senha, sem senha e só para leitura, receber o que ela guardou e voltar depois de perder a conexão.
- Administrar um repetidor perto e outro a alguns saltos: os tempos de espera são estimados.
- Reações nos dois sentidos com o app do Meshtastic, com o MeshCore One e com a versão para PC.

## 0.2.0

Pedida pelo mantenedor em 27/12/2026 ("Prossiga com as novas partes"). No código:

- Contar ao mapa público onde a rede ouviu o rádio, pelos sinais do modo ativo. Quem já usava o app é perguntado uma vez; há uma opção em Configurações, em Mapeamento. O mapa mostra um ponto branco, no app e em `/meshmapper`.

Antes de publicar: o recebimento e a política de privacidade no pt2vhf-site.

Falta testar com rádio real: o ponto branco no mapa público depois de um sinal repetido.

- **Suporte a rádios MeshCore**, pedido pelo mantenedor em 27/12/2026: conexão por Bluetooth e cabo com o firmware Companion, nós, enlaces, tráfego, mensagens, rota, telemetria e cobertura, com o filtro de rede no mapa. As medições do MeshCore ficam só no celular.

Falta testar com rádio MeshCore real:
- O pareamento com o PIN e a volta da conexão, em placas ESP32 e nRF52.
- O cabo: reconhecer o firmware sem reiniciar a placa, e trocar entre um Meshtastic e um MeshCore com o mesmo chip USB.
- Mensagens nos dois sentidos, com as confirmações, e a repetição ouvida em canal.
- Rota até repetidores próximos e distantes, e telemetria.

Fora daquela etapa, e feito depois: ver "0.3.0".

## 0.1.3

Pedida pelo mantenedor em 26/12/2026 ("implemente e suba para o play"). No código, PR 10:

- Toque longo em um nó, na aba Nós e no mapa: apelido local, favoritar, mensagem, ver no mapa e perguntas.
- Trace route nó por nó, com SNR na cor da qualidade, e a rota destacada no mapa, ida contínua e volta tracejada.
- Mais paciência ao enviar: novas tentativas também por tempo, até 8 envios ou 24 horas. Em canal, por até 2 horas e só o que o rádio não chegou a transmitir.
- Configurar o rádio conectado, com conferência depois de gravar.
- Aviso de rádio ocupado com atalho para "Forçar parada" do app Meshtastic. Forma aceita pelo mantenedor: "de acordo".
- Cobertura como mapa de calor, com a cor pela qualidade do sinal.
- Avisos da rede, análise de enlace, cópia de segurança, gráficos de cada nó, saúde dos repetidores e resposta automática a "teste", trazidos do PC.

Falta testar com rádio real:
- Configurar o rádio: ler tudo, gravar, o reinício e a conferência, por Bluetooth e por cabo.
- As novas tentativas com o rádio ocupado ou fora de alcance, e se o destinatário recebe repetida quando só a confirmação se perde.
- A volta automática depois de parar o app Meshtastic.
- Resposta a "teste" e avisos da rede em uma rede de verdade.
- O mapa de calor e a rota no mapa em celular real: aparência e fluidez.

Antes de publicar: política de privacidade nova no pt2vhf-site.

Fora, por escolha do mantenedor: inglês e espanhol.

## 0.1.2

Pedido pelo mantenedor em 26/12/2026 ("pode fazer a nova versão"). No código, PR 7:

- Consultar nós pela rede: rota, telemetria, posição e dados do nó.
- Mapa: marcadores do PC por função, só o mapa na tela, enquadrar só os nós, escolher o que ver, enlaces com cor, espessura e tipo de linha, tema claro, escuro ou automático.
- Aba Nós em tabela, com colunas e ordem à escolha, só online ou todos, favoritos e apelidos.
- Presença e completar os nós sozinho: desligados de fábrica, com aviso ao ligar.
- Modo ativo ligado depois do aceite na primeira abertura; quem já usava o app vê o aviso uma vez.
- Mensagens com o layout do PC, estados com tiques, toque longo, busca, emojis e guardar a não entregue por 24 horas.
- Configurações por categoria: Conexões, Mapa, Mapeamento, Nós, Mensagens, Notificações, Retenções e Sistema.
- Conexões: só rádios Meshtastic na lista, MeshCore marcado como não suportado, e conexão automática com cabo primeiro e pareados depois.

Falta testar com rádio real:
- Os quatro pedidos aos nós, e se o pedido de dados do nó mantém o nome deste rádio no outro nó.
- Favoritos nos dois sentidos com a lista do rádio.
- Reenvio: cada envio sai com número de pacote novo, pois o rádio parece descartar números repetidos vindos do celular (não confirmado no firmware). Se só a confirmação se perder, a mensagem pode chegar duas vezes.
- Conexão com um rádio só pareado no Android, e a lista Bluetooth nos celulares em que apareciam aparelhos errados.
- Fluidez do mapa com muitos nós e enlaces.

Antes de publicar: política de privacidade nova no pt2vhf-site.
