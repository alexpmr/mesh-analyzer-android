# Backlog — PT2VHF Mesh Analyzer para Android

Issue da v0.1: https://github.com/alexpmr/mesh-analyzer-android/issues/1

## v0.1 — mapa, mensagens e mapeamento de cobertura

No código: nós, enlaces, tráfego e mensagens; mapeamento do PT2VHF Mesh Mapper; envio com `client: "mesh-android"`; tela de abertura igual à da versão Windows.

Pendente antes de publicar:
- Testar com rádio real: Bluetooth e cabo, NodeDB, receber e enviar em canal e conversa direta, medições no mapa público.
- Site: campo `client` no envio (PR 206 do PT2VHF-Site) publicado antes da primeira versão do app.
- Site: produto do app no `update.php` e no `updates.json`. O app consulta `product=meshanalyzer`; os outros apps Android do site usam `aprs-android` e `sat-android`, então vale decidir o nome antes de criar.
- Site: política de privacidade que cite o Mesh Analyzer (PR 208 do PT2VHF-Site), em `/privacidade-meshanalyzer`, que o app já abre.
- Google Play: a 0.1.0 está no teste interno desde 25/12/2026 (`com.pt2vhf.meshanalyzer`). Falta a ficha do app, necessária para o teste fechado.
- Mapa em OpenGL desde a 0.1.1: conferir a fluidez em celular real.

## Próxima versão

- **Consultar nós pela rede** (escolhido pelo mantenedor em 26/12/2026): nos detalhes do nó, pedir rota (traceroute), telemetria e posição, com a resposta na tela. No código; **falta testar com rádio real**.

Só registrados, a pedido do mantenedor em 26/12/2026; não implementar até o pedido de versão nova:

- **Mapa: marcadores com o mesmo padrão da versão do PC** ("usar ícones dependendo do tipo do nó", "use o mesmo perfil da versão pc"; a imagem de exemplo é o mapa do PC). Referência: `NODE_ROLE_META`, `nodeRoleSvg` e `nodeRoleIcon` em `mesh_analyzer/ui.html` do PT2VHF-Mesh-Analyzer (v0.7.8).
  - Desenho pela função (role) que o nó informa: um para cada uma das 13 (rádio portátil = Client, casa com antena = Client Base, torre = Router etc.) e losango com "?" quando não é informada.
  - Círculo `#142533` com traço `#f0f5f8` e anel de 2,5: verde `#2ecc71` se ouvido nas últimas 2 horas, laranja `#e9a94d` se não.
  - Nome acima do marcador, em etiqueta escura.
  - Esmaecido (40%): no PC, nó que não respondeu a 2 ou mais checagens de presença nem transmitiu desde a última. Depende das checagens da coluna Presença, abaixo.
  - Hoje o Android usa a cor para outra coisa (laranja: seu rádio; azul: por rádio; roxo: MQTT). Definir como mostrar o próprio rádio e o MQTT, e atualizar o texto de "Ver no mapa".
- **Mapa: deixar só o mapa** ("tirar a parte inferior que mostra o texto sobre a cobertura. Deixar só o mapa mesmo"). O painel de baixo também tem Parar/Iniciar, Escolher rádio, o aviso do estado da conexão e o "Mais" (Meu sinal, Minhas estatísticas, Histórico, trocar rádio, versão e marca registrada): ao tirá-lo, achar outro lugar para eles.
- **Configurações: escolher o que ver no mapa** ("inclua uma opção de seleção do que se quer ver, dentro de configuração. Use as mesmas opções da versão pc"). Referência: menu **Ver** do PC (`mapVisibilityPanel` em `mesh_analyzer/ui.html`, v0.7.8).
  - Já existem no Android, no botão de camadas do mapa: nós, enlaces por rádio, MQTT (nós e enlaces juntos; no PC, só os enlaces) e minha cobertura.
  - Faltam: Selecionar tudo / Remover tudo, contagem ao lado de cada opção, waypoints, animar tráfego, mostrar nomes curtos, radar meteorológico com opacidade, rotas de traceroute e gargalos, e o período (24 h, 7 ou 30 dias).
  - A cobertura do PC é o SNR das recepções diretas por área; a do Android é onde o celular ouviu a rede.
  - As opções de MeshCore do PC (protocolo, anel violeta, caminhos) não se aplicam: o app só fala com Meshtastic.
  - A seleção vai para Configurações > Mapa > Ver; decidir se o botão de camadas do mapa continua como atalho.
- **Ver a cobertura do Mesh Mapper** ("uma opção que é ver a cobertura, que consulta o mapa do app mesh mapper"), na mesma seleção. O app já consulta esse mapa em `https://www.pt2vhf.com/meshmapper_data.php` (`PublicMap.kt`) e o mostra pela opção "Cobertura do mapa público", ligada de fábrica. Definido pelo mantenedor em 26/12/2026: fica em **Configurações > Mapa > Ver > Mostrar cobertura**, ligado ou desligado, **ligado por padrão**. O texto da opção deve dizer que é a cobertura do Mesh Mapper. "Minha cobertura", a deste celular, continua como opção separada (sugestão).
- **Enquadrar só os pontos** ("opção enquadrar deverá enquadrar só os pontos, não a cobertura registrada"). Leitura: pontos = os nós que aparecem no mapa. Hoje o botão enquadra a cobertura deste celular e a do mapa público e só aparece quando há cobertura (`MainActivity.kt`); passa a depender de haver nós no mapa. Mudar junto o nome do botão ("Enquadrar a cobertura"), o README e o `smoke.sh`.
- **Aba Nós em tabela, como no PC** ("mostre dessa forma como na versão PC"; a imagem de exemplo é a tabela de nós do PC). Referência: `nodeCols` em `mesh_analyzer/ui.html`.
  - Colunas da imagem: apelido, nome longo, nome curto, chave, função (role), hardware, saltos, bateria, tensão, distância, SNR, última interação, última posição, presença e ID. No topo, busca, total de nós e o ponto de onde saem as distâncias.
  - Escolher em Configurações quais colunas aparecem, e ordenar por qualquer uma tocando no título ("todas as colunas podem permitir organizar por elas"). Como no PC, guardar a escolha e a ordem.
  - O app ainda não guarda: apelido, chave, hora da última posição e presença. A distância dá para calcular: do rádio ou, sem posição dele, do celular (sugestão). A presença depende do item seguinte.
  - Sugestão para a tela estreita: rolagem lateral, com o nome fixo à esquerda e poucas colunas ligadas de fábrica.
- **Coluna Presença, com checagens automáticas** ("pode incluir", mantenedor em 26/12/2026). As checagens **fazem o rádio transmitir sozinho**. Como o PC faz (`mesh_analyzer/automations.py`, v0.7.8), ligado de fábrica e com opção de desligar:
  - Checa nós ouvidos por rádio e calados há mais de 2 horas e até 72 horas. Pula Client Mute, Tracker, TAK Tracker e Sensor, que não respondem ou dormem.
  - Até 24 consultas automáticas por hora, metade para presença, com pelo menos 60 segundos entre elas; para com o canal acima de 25% ou a transmissão do próprio rádio acima de 7%.
  - Sem resposta, tenta de novo em 30 minutos, 1 h, 2 h, até 24 h. A coluna mostra "respondeu há…" ou "sem resposta (n)", e dois ou mais silêncios esmaecem o nó no mapa.
  - Sugestão para o Android: vir desligado, com aviso ao ligar, como o modo ativo, e transmitir só com o app conectado ao rádio.
- **Aba Nós: só online ou todos** ("uma opção na aba nós para mostrar só os nós online ou tudo"). Decidido pelo mantenedor em 26/12/2026: online é o nó ouvido nas últimas 2 horas, o mesmo critério do anel verde do mapa.
- **Pedir os dados do nó (node info)** ("ao clicar um nó, permita fazer as perguntas de node info, posição, bateria, etc."). Rota, telemetria (bateria, tensão, uso do canal) e posição já estão no código, nos detalhes do nó, abertos pela aba Nós ou pelo mapa. Dos quatro pedidos do PC (`remote_queries.py`), falta só o node info: nome, hardware, função e chave. O pedido leva os dados do próprio rádio; conferir com rádio real se um pedido vazio, como o do PC, não apaga o nome dele no outro nó.
- **Configurações: completar os nós sozinho** ("um recurso que permita de forma automática, completar com as informações que faltam, como node info, bateria, posição, etc. para que os nós fiquem o mais completos possível"). O PC já faz: `NodeEnrichment` em `mesh_analyzer/automations.py`. Também **faz o rádio transmitir sozinho**.
  - Pede o que falta ou ficou velho aos nós ouvidos nas últimas 24 horas. No PC, os prazos são: node info 30 dias, posição 7 dias, telemetria 1 dia e rota 14 dias.
  - Uma fila única com as checagens de presença, com os mesmos limites (até 24 pedidos por hora, 60 segundos entre eles, parar com o canal ocupado), para os dois juntos não passarem do teto. É assim no PC.
  - Os pedidos feitos à mão passam na frente e respeitam os mesmos intervalos.
  - Em Configurações: ligar e desligar, e escolher quais dados pedir. Sugestão: vir desligado, com aviso ao ligar, valendo também para a presença.
  - Depende do pedido de node info.
- **Configurações, seção Mapeamento: cobertura ativa ligada por padrão** ("injetar ao servidor mapper, os locais de cobertura automaticamente e de forma ativa, postando algo a cada minuto quando pertinente, ligado por default"). Leitura: o rádio transmite um sinal de teste até uma vez por minuto, e as medições vão sozinhas ao servidor do Mesh Mapper.
  - Já existe: o envio automático das medições ao servidor (`UploadWorker.kt`), ligado depois do aceite do primeiro uso, e o modo ativo (`ActiveMode.kt`), **desligado** de fábrica. Falta principalmente ligar o modo ativo por padrão e juntar os dois na seção Mapeamento.
  - Canal: o sinal vai no canal principal, com um salto só, sem localização; leva o número do rádio.
  - "Quando pertinente": a sugestão apresentada ao mantenedor, junto com o aceite, foi "só em movimento ou onde ainda não há medição". A regra atual já cobre isso, exigindo as duas coisas. No máximo um por minuto, depois de andar 100 m, em lugar ainda sem resposta, com o canal abaixo de 25% de ocupação e fora das áreas privadas.
  - Hoje o servidor recebe a força da repetição ouvida, mas não que o rádio foi ouvido ali. Enviar isso também exige mudar o `meshmapper_upload.php` e a política. Decisão do mantenedor.
  - **Decidido pelo mantenedor em 26/12/2026:** pedir um aceite na primeira abertura; depois dele, já fica ligado. O aviso do primeiro uso hoje só cobre o envio da localização: acrescentar que o rádio transmite. Sugestão: quem já usa o app vê o aviso de novo antes de o modo ligar.
  - Política (`privacidade-meshanalyzer.html` no pt2vhf-site): a seção "Modo ativo, opcional" diz que vem desligado e tem aviso próprio; mudar antes de publicar a versão. Conferir também o README e os textos do app.
  - Segurança de dados do Play: ligar o modo por padrão não acrescenta tipo de dado, pois a localização precisa já é enviada. Conferir as respostas quando o formulário for preenchido; elas mudam se o servidor passar a receber mais dados.
  - Soma-se às checagens automáticas dos nós: decidir um teto comum de transmissões.
- **Aba Mensagens com o layout do PC** ("use o mesmo layout da versão pc"). Referência: `viewMessages`, `renderChat` e `messageBubbleHtml` em `mesh_analyzer/ui.html`, v0.7.8. O que o PC tem e o Android não:
  - Lista: canal principal sempre em primeiro e favoritos (★) logo abaixo, depois as conversas pela mais recente e os demais nós conhecidos, mesmo sem conversa; campo para pesquisar nó.
  - Balões no canal: avatar com as iniciais, remetente em cima com cor própria, nome curto e ID; mensagens seguidas da mesma pessoa agrupadas.
  - Embaixo de cada mensagem enviada, data/hora e estado ("mostrar a data/hora embaixo, o status (relógio quando emitindo), 1 tick verde enviado e 2 quando algum nó recebeu, ou algo assim, como está lá", mantenedor em 26/12/2026). Hoje o Android mostra data, hora e o estado em texto. Como no PC:
    - `◷` areia `#efd1a2`: enviando (`SENDING`).
    - `✓` verde `#34c759`: o rádio do usuário aceitou (`SENT`). Ainda não prova que alguém ouviu.
    - `✓✓` verde: algum nó repetiu a mensagem (`REPEATED`) ou, em conversa particular, o destinatário confirmou (`DELIVERED`). Não quer dizer lida.
    - `!` rosado `#f8afaf`: falhou ou ninguém confirmou (`FAILED`, `UNCONFIRMED`), com Reenviar no toque longo. O mantenedor não citou este caso.
    - Hora: no PC, mensagem de hoje mostra "agora", "há 5 minutos" ou "há 2 horas", e as outras, data e hora completas. Sugestão: pôr a data e a hora completas e o estado por extenso nos Detalhes da entrega, e também para leitores de tela.
  - Responder com citação, em bloco no balão. O PC manda a citação no próprio texto (`↪ Autor: trecho`, e a resposta na linha de baixo): usar o mesmo formato, para os dois se entenderem.
  - **Com toque longo** na mensagem ("long press em uma mensagem, permitir responder, reenviar e ver os detalhes da entrega", mantenedor em 26/12/2026; no PC é um clique): Responder, Reenviar (só as que falharam, avisando que pode duplicar) e Detalhes da entrega (saltos, último retransmissor, SNR, RSSI e Ver rota). Hoje o toque longo seleciona o texto para copiar: pôr "Copiar" no mesmo menu (sugestão).
  - Busca no histórico, com período (7 dias, 30 dias, 1 ano, tudo) e ida até a mensagem.
  - Ao escrever: seletor de emojis, atalhos como `:)` virando emoji, e sugestão de nomes ao digitar `@`.
  - Botão "↓ Novas mensagens" ao ler o histórico, em vez de pular para o fim.
  - Já existe no Android: prévia da última mensagem, não lidas, contador até 220 bytes.
  - Celular: no PC, lista e conversa ficam lado a lado. Sugestão: manter uma tela para cada, como hoje, e lado a lado só em tablet ou com o celular deitado.
  - Depende de favoritar nós (item abaixo) e de apelidos, que o app ainda não tem.
  - Fora do layout do PC, só sugestão: reagir com emoji. O app já mostra as reações que chegam.
  - Fora deste item, por enquanto: "Canais…" (editar os canais do rádio) e as mensagens agendadas e respostas automáticas do PC.
- **Favoritar nós** ("nos nós, permitir favoritar. Na aba mensagens, nós favoritos ficam em primeiro lugar").
  - Estrela para marcar e desmarcar, nos detalhes do nó e na lista da aba Nós. Na tabela, a estrela é também uma coluna que ordena (sugestão).
  - Na aba Mensagens, leitura: primeiros entre os nós, logo abaixo do canal principal, como no PC; entre eles, a conversa mais recente em cima.
  - No PC, a lista de favoritos é a mesma do rádio, nos dois sentidos (`setFavorite`/`removeFavorite`): favoritar com o rádio conectado também marca nele, e sem rádio fica pendente até conectar. Sugestão: fazer igual, enviando cada mudança uma vez por conexão. É comando local, sem transmissão. Conferir com rádio real.
- **Configurações > Notificações: som ao chegar mensagem** ("som quando chegar alguma mensagem, com possibilidade de ligar e desligar").
  - Já existe: aviso do Android a cada mensagem nova, com o som padrão do celular (`MessageNotice.kt`), se a pessoa permitiu notificações. Só dá para calar nas configurações do Android, e a conversa aberta na tela não avisa.
  - Falta: a seção Notificações com o botão liga/desliga do som. Desligado, o aviso continua aparecendo, sem som. Sugestão: ligado por padrão, que é o que já acontece hoje.
  - Se o Android estiver com as notificações do app bloqueadas, dizer isso ali, com atalho para liberar.
  - O PC tem também 6 sons, volume e botões separados para particulares e canais: sugestão de separar particulares e canais, e deixar o tipo de som e o volume com o Android.
  - Não confundir com "Som ao ouvir a rede" e "Som ao perder o rádio", que já existem e são do mapeamento.
- **Configurações > Mapa: aparência dos enlaces** ("mostrar/esconder os enlaces entre os nós, tipo de linha, espessura e cor"). Mostrar e esconder fica no item de escolher o que ver, em Configurações > Mapa > Ver.
  - Cor e espessura, separadas para rádio e MQTT, com os valores do PC (`mapRfColor`, `mapRfWidth`, `mapInternetColor`, `mapInternetWidth`): rádio amarelo `#ffff00`, espessura 2; MQTT vermelho `#ff3322`, espessura 3; de 1 a 12. Hoje o Android usa azul para rádio e roxo para MQTT, fixos em `MeshMap.kt`.
  - Tipo de linha: o PC não deixa escolher; é contínua para rádio e pontilhada para MQTT. Sugestão: contínua, tracejada ou pontilhada para cada um, com o padrão do PC, e um aviso quando os dois ficarem iguais, porque o traço é o que separa enlace de rádio de internet.
  - Botão para restaurar os padrões, como no PC, e uma linha de exemplo ao lado das opções (sugestão). Conferir se o amarelo aparece bem no mapa claro.
- **Configurações > Retenções** ("usar o mesmo da versão pc"). Referência: `retentionLabels` e `retentionOptions` em `mesh_analyzer/ui.html`.
  - Prazo separado para cada tipo: Nunca apagar, 1, 7, 30, 90, 180, 365, 730 ou 1825 dias. **Padrão de todos: Nunca apagar.** A limpeza roda a cada hora.
  - Tipos do PC: nós e identificação, pacotes e tráfego, mensagens e conversas, histórico de posições, traceroutes, enlaces, logs e eventos, waypoints.
  - "Limpar" em cada tipo e "Executar limpeza agora", os dois com confirmação. O botão "Apagar nós, tráfego e mensagens" que já existe continua como atalho (sugestão).
  - No celular só valem hoje nós, pacotes, mensagens e enlaces. O app não guarda histórico de posições (só a última), nem traceroutes, waypoints ou eventos em separado: incluir cada tipo quando passar a guardar.
  - **Tráfego:** hoje ficam só os 20.000 pacotes mais recentes (`MeshStore.kt`). "Nunca apagar" de verdade faria o banco crescer sem limite. Sugestão: manter um teto de quantidade, maior e escolhido pela pessoa, junto com o prazo, e mostrar o espaço usado. Decisão do mantenedor.
  - Nada disso reduz o que o app guarda hoje. Favoritos e apelidos não devem sumir com a limpeza de nós (sugestão).
  - As medições de cobertura não estão nas retenções do PC: continuam sem prazo, a menos que o mantenedor peça.
  - Mudar o limite de 20.000 no README e na política de privacidade, que o citam.
- **Configurações > Conexões: só rádios na lista Bluetooth** ("mostrar apenas os nós ble que tem meshtastic ou meshcore e não tudo que tem pareado no celular").
  - Hoje os aparelhos por perto entram pelo serviço que anunciam (`6ba1b218-…`, o do Meshtastic) ou pelo nome. Os conectados ou pareados entram **só pelo nome**, se terminar em `_` e quatro dígitos hexadecimais (`isRadioName`), o que deixa passar outros aparelhos com nome parecido e esconde rádios renomeados.
  - Passar a confirmar pelo serviço: o que o aparelho anuncia, os que o Android guardou de um pareado (`BluetoothDevice.uuids`, que pode vir vazio em aparelhos BLE) ou já ter funcionado neste app. Um pareado sem confirmação não aparece até ser visto por perto (sugestão).
  - MeshCore, como o PC reconhece (`device_detection.py`): nome começando em "MeshCore-" e o serviço `6e400001-…`. Esse serviço, sozinho, não basta: é genérico, e outros aparelhos o usam.
  - Pedir ao mantenedor os nomes dos aparelhos errados que aparecem na lista, para testar.
- **Conexão automática ao abrir o app** ("prioridade para o otg e em segundo lugar, algum nó ble que esteja ativo e pareado").
  - Já existe: ao abrir, um rádio no cabo é usado sozinho, mesmo com outro escolhido, se for de fabricante conhecido (`watchCable`). Sem cabo, conecta ao último rádio usado e, depois de 10 segundos, a outro que **já tenha funcionado no app**.
  - Falta: usar também um rádio Bluetooth pareado no Android, por perto e nunca usado no app. Ordem: cabo, último usado, outros conhecidos, pareados por perto.
  - Cuidados (sugestão): se o rádio estiver em uso pelo app oficial, não tomar a conexão, já que ele entrega cada pacote a um app só; e manter o aceite do primeiro uso antes da primeira conexão, que pode ligar uma opção no rádio e reiniciá-lo.
- **Suporte a rádios MeshCore** (a decidir pelo mantenedor). O app só fala Meshtastic: sem isso, um rádio MeshCore na lista não conecta. O PC usa o protocolo Companion (`meshcore_driver.py`, `meshcore_data.py`), que teria de ser feito em Kotlin para o Bluetooth e o cabo; é um trabalho grande, à parte. Até lá, sugestão: mostrar o rádio MeshCore marcado como "ainda não suportado", sem deixar escolher. Se for feito, valem também as opções de MeshCore do menu Ver.
- **Guardar a mensagem não entregue e enviar quando o nó voltar** ("se não chegar ao destinatário por algum erro, guarde a mensagem para enviar quando o nó se fizer presente de novo"). O PC não faz isso: lá só há Reenviar, à mão.
  - Leitura: vale para conversas particulares. No canal não há um destinatário para confirmar.
  - Guardar quando o rádio recusar, quando ninguém confirmar ou quando a mensagem foi repetida mas o destinatário não confirmou em 3 minutos (hoje fica em `REPEATED` para sempre).
  - Enviar quando chegar pelo rádio um pacote novo do destinatário, alguns segundos depois. O que o rádio entrega ao conectar, já antigo, não conta. O app precisa estar conectado.
  - **Decidido pelo mantenedor em 26/12/2026:** estado próprio "aguardando o nó", opção de cancelar e validade de 24 horas. No toque longo, também "enviar agora" (sugestão).
  - Outros limites (sugestão): no máximo 5 tentativas, uma mensagem por vez e na ordem em que foram escritas, parando com o canal ocupado. Vencido o prazo ou as tentativas, vira falha, com Reenviar.
  - Duplicata: se só a confirmação se perdeu, a mensagem já chegou. Tentar de novo com o mesmo número de pacote, que o nó de destino pode reconhecer como repetido; conferir no firmware e com rádio real, porque ele só lembra dos pacotes por um tempo. Uma confirmação atrasada cancela o reenvio.
  - Ligado por padrão, com opção de desligar (sugestão).
- **Configurações > Sistema: mapa claro, escuro ou automático.** Hoje há só o botão "Mapa escuro", na seção Mapa.
  - Automático segue o tema claro ou escuro do celular e muda na hora. Sugestão: automático como padrão, mantendo a escolha de quem já ligou o mapa escuro.
  - Trocar o botão atual pelas três opções, no lugar pedido, para não haver duas configurações do mesmo mapa. Mudar o `smoke.sh`, que toca em "Mapa escuro".
  - Mapa sem internet: o download guarda só o estilo em uso, claro ou escuro. No automático, avisar qual foi baixado ou baixar os dois (sugestão), para o mapa não ficar vazio à noite.
