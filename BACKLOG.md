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

## Próxima versão

Só registro: implementar quando o mantenedor pedir a versão.

- **Aba Mensagens só com quem tem mensagens**, pedido pelo mantenedor em 27/12/2026: "só mostrar os nós e canais que tiveram mensagens. Hoje ele mostra todos os nós." Hoje a lista (`inbox`, em `Messages.kt`) junta às conversas o canal principal, os favoritos, os outros canais e todos os nós alcançáveis.
  - A definir ao implementar: como começar uma conversa nova. Para um nó já existe o toque longo na aba Nós e no mapa; para um canal ainda sem mensagens, a lista é hoje o caminho.
- **Engrenagem em todas as telas**, pedido pelo mantenedor em 27/12/2026. Hoje o botão de Configurações só aparece no mapa; faltam as abas Nós, Mensagens e Tráfego.
- **Mapeamento ativo ligado por padrão**, pedido pelo mantenedor em 27/12/2026. Hoje o modo ativo nasce desligado e liga quando a pessoa aceita o aviso "O rádio vai transmitir", na primeira abertura; com "Agora não", fica desligado.
- **"(recomendado)" nos botões de aceite do mapeamento e do mapa público**, pedido pelo mantenedor em 27/12/2026: "botão para aceite de mapear, incluir "(recomendado)" ao lado, para indicar que é importante". Vale para os dois avisos da primeira abertura: "Ligar", no do modo ativo (`active_accept`), e "Aceitar", no de localização, que autoriza o envio ao mapa público ("sim, no mapa público").
  - Ao implementar: o "Aceitar" (`accept`) também é usado em outros avisos, então o de localização precisa de texto próprio. Conferir antes se "(recomendado)" nesse botão atende às regras do Google Play para o aviso de localização.
- **Envio para o mapa público ligado por padrão**, pedido pelo mantenedor em 27/12/2026. Hoje a opção já nasce ligada (`share`, em `Settings.kt`), mas nada é gravado nem enviado antes do aceite do aviso de localização.
  - Decidido pelo mantenedor em 27/12/2026, sobre começar a enviar só depois do aceite na primeira abertura: "Sim, de acordo com a marcação da pessoa." Leitura, para os dois itens: as opções vêm marcadas, nada transmite nem é enviado antes do aceite, e vale o que a pessoa marcar. Quem já escolheu "Agora não" ou desligou uma opção continua como escolheu. O aviso de localização segue separado, por exigência do Google Play.
  - Conferir antes de publicar: a política de privacidade no site e as declarações do Google Play precisam descrever o mesmo comportamento.
- **Procurar rádios ao entrar em Configurações e listar todos**, pedido pelo mantenedor em 27/12/2026: "quando entrar em configurações, iniciar um scan de dispositivos disponíveis e listar todos. Hoje só mostra 3, mesmo havendo mais."
  - Complemento do mantenedor, no mesmo dia: "não se limitar aos que já foram usados e sim, mostrar todos os que estão disponíveis. Tire o botão Esquecer." A parte do Esquecer mudou depois, ver abaixo.
  - Botão de procurar, também do mantenedor no mesmo dia: "ao clicar em procurar outro rádio, ele refaz um scan e atualiza, mostrando os nós que estão ligados e próximos para poder clicar e conectar." Leitura: "nós" são os rádios. O botão refaz a procura na própria lista, que passa a mostrar só os ligados e próximos (e o do cabo), e um toque conecta.
  - Causa, vista no código: Configurações > Conexões (`ConnectionsPage`) lista só os rádios que já funcionaram com o app (`knownRadios`) e o escolhido; a procura só roda em "Procurar rádio" (`RadioDialog`). Não há limite de 3.
  - Decidido pelo mantenedor, no mesmo dia: "De acordo em manter esquecer para ele conectar automaticamente em algum deles que estiver ativo. Mostrar só os que estão ativos." Leitura: **o botão Esquecer fica**, o que substitui o pedido de tirá-lo; o app continua conectando sozinho a um rádio já usado que estiver ativo; a lista mostra só os ativos, já usados ou não.
  - Ao implementar: o Esquecer só faz sentido nos já usados. O rádio conectado deixa de se anunciar, então precisa entrar na lista mesmo sem aparecer na procura.
  - Ao implementar: juntar a procura à lista de Conexões, com o escolhido marcado; procurar só com a tela aberta e com a permissão de Bluetooth, porque o Android recusa procuras repetidas.
  - Continuam fora da procura: rádio conectado a outro aparelho, que deixa de se anunciar, e rádio MeshCore com nome fora dos padrões do firmware (`isMeshCoreName`).
- **Mensagem longa, dividida em blocos**, pedido pelo mantenedor em 27/12/2026: "mensagem, permitir escrever um texto longo. Ao enviar, irá partir em blocos de 220 bytes e enviá-los separadamente." Hoje o botão de enviar trava acima do limite (`Writer`, em `Conversation.kt`).
  - Limites no código (`maxTextBytes`): Meshtastic, 220 bytes. MeshCore, 160 em conversa direta; em canal, 160 menos o nome do rádio e mais 2; em room server, `CORE_POST_BYTES` (151). Então 220 vale para o Meshtastic, e no MeshCore o bloco usa o limite da conversa.
  - Ao implementar: partir entre palavras e nunca no meio de um caractere, pois letra acentuada e emoji ocupam mais de um byte; enviar em ordem, um bloco por vez, com a pausa de dois segundos que o rádio pede entre textos; mostrar antes de enviar em quantas mensagens o texto vai sair.
  - A definir: numerar os blocos, como "1/3", o que gasta alguns bytes de cada um; um número máximo de blocos, porque cada um ocupa o canal; e o que fazer com os seguintes quando um não é entregue.
- **Toque longo em um nó na aba Mensagens**, pedido pelo mantenedor em 27/12/2026: "mensagens, ao clicar em um nó, long press, adicionar um recurso de ver detalhes sobre este nó, permitir node info, ping, traceroute, etc."
  - O menu já existe na aba Nós e no mapa (`NodeMenu`): detalhes, apelido, favorito, ver no mapa e perguntar rota (traceroute), telemetria, posição e dados do nó (node info). Falta abri-lo pela lista de conversas (`TalkRow`, em `Messages.kt`), que só tem o toque simples, e, em um canal, pelo autor de uma mensagem.
  - O ping não existe no app. Proposta: um pedido curto ao nó que mostre se ele respondeu e em quanto tempo. A definir como fazer em cada rede.
- **Resultado do traceroute em um popup**, pedido pelo mantenedor em 27/12/2026: "mostrar o resultado de um traceroute em um popup mostrando todo o caminho percorrido".
  - Hoje o caminho já aparece nó por nó, na ida e na volta, com o SNR de cada trecho (`RouteResult`), mas dentro dos detalhes do nó, junto das perguntas (`Questions.kt`). Falta uma janela própria, que abra quando a resposta chega, com o botão para ver no mapa.
  - Ao implementar: usar o mesmo popup nas abas Nós, Mensagens e no mapa. Enquanto espera, mostrar que o pedido está em andamento; sem resposta, dizer isso no popup. A volta pode não vir, e nós que não se identificam aparecem como desconhecidos.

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
