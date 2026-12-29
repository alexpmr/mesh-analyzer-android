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

## 0.5.1

Pedida pelo mantenedor em 28/12/2026 para o teste fechado: a política do Google Play sobre conteúdo gerado por usuários exige bloquear, denunciar e aceitar regras em apps com mensagens. No código:

- **Bloquear um nó**, no menu da mensagem, no menu do nó e nos detalhes dele. Mensagens, reações, pontos marcados e textos na aba Tráfego deixam de aparecer, sem aviso e sem resposta automática. Continuam guardados e voltam ao desbloquear, também em Configurações > Mensagens. Em canal do MeshCore, em que só o nome identifica quem escreve, vale para quem tiver o mesmo nome.
- **Denunciar um nó ou uma mensagem**: o app prepara um e-mail para o contato público, e quem envia é a pessoa.
- **Regras de uso**, aceitas antes de escrever ou reagir, também por quem já usava o app. Ficam em Configurações > Mensagens.

Falta testar com rádio real: bloquear em conversa direta, canal e sala, nas duas redes.

## Depois da 0.5.0

Só registro. Itens ditados pelo mantenedor:

- **Foto pequena do rádio junto com o modelo de cada nó** (28/12/2026: "mostrar uma foto pequena junto com o modelo do rádio dos nós", "só que menor", com uma tela do Web Flasher do Meshtastic como exemplo). Vale também para a versão do PC, registrada no `BACKLOG.md` de lá.
  - **Onde (proposta):** 24 dp ao lado do modelo na tabela da aba Nós, 56 dp nos detalhes do nó, 32 dp no cartão que abre ao tocar em um nó no mapa. O exemplo tem cerca de 130 pontos de largura. Os marcadores do mapa continuam com o desenho da função.
  - **Origem:** desenhos SVG do repositório `meshtastic/web-flasher`, em `public/img/devices`, e a lista `public/data/hardware-list.json`, que liga o modelo (`hwModelSlug`, o mesmo nome que o app já guarda) à figura.
  - **Licença:** o repositório é GPL-3.0, compatível com a do app. Não há licença à parte para as figuras. Incluir o crédito e a origem no app e no repositório. O código não cede marcas: algumas figuras trazem o logotipo do fabricante, e o app só as mostra para identificar o rádio. Deixar de fora `meshtasticd_tux.svg` (rádio em Linux), que diz "All rights reserved" no próprio arquivo e traz o logotipo do Meshtastic; usar o desenho neutro.
  - **Cobertura, medida em 28/12/2026:** 113 modelos na lista, 92 com figura. Ficam sem, entre outros, Heltec V1 e V2, T-LoRa V1 e V2, Nano G1 e Station G1. Sete modelos têm mais de uma figura, conforme a caixa ou a versão, e o nó só informa o modelo: usar a primeira. Uma figura citada na lista não existe no repositório.
  - **Peso:** os 101 SVG somam 6,9 MB. Convertidos para WebP de 144 pontos, cerca de 0,3 MB. Levar dentro do app, sem baixar nada pela internet, para funcionar sem rede e não contar a ninguém que rádios a pessoa vê.
  - **Modelo desconhecido ou sem figura:** um desenho neutro de rádio, com o nome do modelo ao lado, sem chutar um parecido.
  - **MeshCore:** o anúncio de um nó diz a função, não o modelo da placa, então não há foto a mostrar para os outros nós. Só o rádio conectado informa o modelo, como texto livre. Para os demais, o desenho da função. O `flasher.meshcore.dev` (MIT) tem algumas figuras próprias, mas isso não resolve a falta do modelo.
  - A lista envelhece: atualizar as figuras a cada versão do app, com um script no repositório.
- **Mostrar todos os canais do rádio em Mensagens, também os que têm chave** (28/12/2026, relato que o mantenedor passou: "sinto falta no app de consultar e receber mensagem dos canais da rede que tem chave de criptografia [...] vem canal 0, canal 1 etc mas só vai aparecer se você receber uma mensagem direta").
  - **Como está na 0.5.0, visto no código:** o app lê do rádio todos os canais ligados, com chave ou sem. A lista de Mensagens só mostra conversa que já tem mensagem (`Inbox.talks`, em `Messages.kt`), por pedido da 0.4.0 ("só mostrar os nós e canais que tiveram mensagens"). O canal vazio só aparece em "Nova conversa", onde já dá para abrir e escrever.
  - **Proposta:** a lista mostra sempre os canais ligados no rádio, no alto, mesmo vazios, com "Nenhuma mensagem ainda". Os nós continuam só com mensagem. Isso muda, só para os canais, o pedido da 0.4.0.
  - **Nomes:** "Canal 0" e "Canal 1" aparecem quando o app não tem o nome do canal guardado para aquele rádio. No Meshtastic, todo canal sem nome recebe o nome da predefinição (`channelNames`, em `MeshRadio.kt`), então dois canais sem nome ficam iguais. Mostrar o nome e o número, e um cadeado em quem tem chave própria. A chave não aparece na lista.
  - **MeshCore:** `readChannels` para no primeiro canal que o rádio não responde, e os seguintes somem. Pedir de novo antes de desistir e seguir para o próximo.
  - **Limite:** quem abre a mensagem é o rádio. Canal cuja chave não está gravada nele não pode ser lido pelo app; dizer isso na tela, com atalho para os canais em Configurar o rádio.
  - **A confirmar com quem relatou:** rede (Meshtastic ou MeshCore), versão do app e se o canal já está gravado no rádio.
- **Mensagem pendente continua depois de fechar e reabrir o app** (28/12/2026: "ao enviar uma mensagem ficar como pendente para sair, se fechar o app e voltar, ele não guarda msg pendente para continuar a insistir..", "e precisa.", dito do PC; "android também."). O mesmo item está sendo tratado no PC.
  - **Como está na 0.5.1, visto no código, sem teste em aparelho:** a mensagem pendente fica gravada no celular (tabela `message`, estado `WAITING`, com tentativas e hora da próxima). Ao reabrir, o app conecta e `tend` (`RecorderService.kt`) volta a enviar. Fechar a tela não para o serviço; só "Desconectar" na notificação, forçar parada ou reiniciar o celular param.
  - **Onde ainda se perde:**
    - Com mais de 24 horas desde que foi escrita, o app desiste ao reabrir, sem tentar de novo, mesmo que tenha ficado fechado o tempo todo (`tooLate`, em `MeshStore.kt`).
    - Em canal, `waitLonger` desconta o tempo fechado só do que está em `WAITING`. A que estava saindo na hora de fechar (`SENDING` ou `SENT`) e fica mais de 6 horas assim é dada como perdida ao reabrir.
    - Depois de parado, o serviço não volta sozinho (`START_NOT_STICKY`), nem ao ligar o celular. Nada avisa que ficou mensagem para trás.
    - Em "Só cobertura", ou com outro rádio conectado, a mensagem espera sem dizer por quê. Reações não são reenviadas.
  - **Proposta:** contar o prazo só com o rádio conectado, também nas particulares, e sempre tentar ao menos uma vez ao reabrir, com um limite total de 3 dias para não sair mensagem velha demais. Descontar o tempo fechado também do que estava saindo. Ao desconectar com mensagem pendente, avisar quantas ficaram e que saem na próxima conexão. Mostrar na conversa o motivo da espera.
  - **Testes a incluir:** fechar e reabrir o banco com mensagem em cada estado, em canal e particular, depois de 1, 7 e 30 horas; e fechar o app no meio do envio, no emulador.
  - **O que o Android não permite:** iniciar sozinho, em segundo plano, um serviço que usa a localização. Depois de reiniciar o celular é preciso abrir o app.
- **Mapa de calor como o da página de mapeamento, e escolha da forma de ver em Configurações** (29/12/2026: "mapa de calor como na página de mapeamento. Permitir alterar a forma de ver o mapeamento em configurações. padrão mapa de calor."). Leitura: a página é `www.pt2vhf.com/meshmapper`.
  - **Como está na 0.5.1:** já há um mapa de calor, com as mesmas cores e a mesma conta de intensidade, mas pintado de outro jeito. No app (`addCoverage`, em `CoverageMap.kt`), cada leitura é um círculo de uma cor só, que fica transparente na borda, e um cobre o outro. No site (`pintaCalor`, em `assets/js/meshmapper.js`), a intensidade é pintada em cinza, em que o mais forte vence, e só depois vira cor. Por isso lá a mancha é contínua e passa do vermelho ao laranja, amarelo e verde até a borda, como em um radar.
  - **Proposta, desenho:** fazer no app a mesma conta do site: pintar a área visível em uma imagem e pôr essa imagem no mapa (`ImageSource`), refeita quando o mapa para e quando chega leitura nova. A camada `HeatmapLayer` pronta do MapLibre não serve, porque soma pontos vizinhos: ficaria vermelho onde há muitas leituras juntas, e não onde a cobertura é melhor.
  - **Proposta, escolha:** em Configurações, "Como mostrar o mapeamento", com o mesmo ajuste repetido no botão de camadas do mapa:
    1. **Mapa de calor** (padrão).
    2. **Pontos:** um ponto por leitura, com a cor pela qualidade do sinal: verde forte, amarelo médio, vermelho fraco. Aqui o vermelho é o contrário do mapa de calor, e a legenda precisa dizer isso.
    3. **Ruído de fundo (estimativa)**, que a página já oferece em "Cor do mapa". Opcional: o mantenedor não pediu.
  - Vale para a cobertura deste celular e a de todos. Do mapa público só chega a faixa de 1 a 4 e o sinal de cada área, então nele um ponto é uma área.
  - A legenda, o texto ao tocar em um lugar e as cores para daltônicos acompanham a escolha. Pontos brancos (a rede ouviu o rádio) ficam nas duas formas. "Nada ouvido" continua fora, como decidido em 27/12/2026.
  - **A conferir ao fazer:** fluidez em celular real com muitas leituras, com o mapa girado e no modo de seguir a direção.
- **Análise de enlace como na versão PC** (29/12/2026: "Análise de enlace como na versão pc").
  - **Já existe na 0.5.1** (`LinkAnalysis.kt`, `Terrain.kt`): perfil do terreno com a curvatura da Terra, linha de visada e zona de Fresnel, sinal estimado, SNR, margem, conclusão e pior ponto, com a mesma conta de difração do PC (Deygout). Só parte do celular ou do próprio rádio e vai até um nó. Só a altura das duas antenas pode ser mudada.
  - **Falta, no PC em Ferramentas > Analisar enlace entre 2 pontos** (`survey.py` e `ui.html`):
    1. Escolher os pontos A e B: qualquer nó, um toque no mapa ou coordenadas digitadas, com os pontos arrastáveis e a conta refeita ao soltar.
    2. A linha no mapa com a cor do resultado e o pior obstáculo marcado nela.
    3. Mudar frequência, potência, ganho e perda de cabo de cada antena e a predefinição LoRa, com lista de aparelhos que já preenche potência e ganho.
    4. Resultado completo: azimute nos dois sentidos, altitude nas pontas, perda no espaço livre, perda por obstrução, sensibilidade, folga e parte livre da zona de Fresnel, com a faixa de 60% no gráfico.
    5. A altura de antena que libera 60% da zona de Fresnel, em A, em B ou nas duas.
    6. SNR e RSSI medianos já recebidos do outro nó em 30 dias, quando uma ponta é o próprio rádio.
    7. Exportar em PDF e copiar as coordenadas.
  - **Origem do relevo:** o app pede 100 altitudes ao Open-Meteo a cada análise. O PC usa os blocos Terrarium (AWS Open Data), com cerca de 30 a 40 m por ponto, guardados para uso sem internet, e deixa o Open-Meteo de reserva. Também corrige altitudes impossíveis (`despike`). Fazer igual, com os mesmos blocos do item seguinte.
  - Manter a abertura pelo nó, já com A e B preenchidos.
- **Relevo com corte, como na versão PC** (29/12/2026: "Corte de relevo como na versão PC"). Leitura: a camada "Relevo com corte" do mapa do PC, não o perfil da análise de enlace, que o app já tem.
  - **No PC** (`getTerrainClass`, em `ui.html`): pinta no mapa só o terreno acima da altitude escolhida em um controle deslizante, de 0 a 3000 m em passos de 50 m, mais escuro perto do corte e mais claro no alto. A altitude máxima do controle (100 a 9000 m), a opacidade (65%) e a cor (#41905b) podem ser mudadas e ficam guardadas.
  - **No app:** não existe.
  - **Proposta:** "Relevo com corte" no botão de camadas, com o controle de corte na lateral do mapa enquanto estiver ligado, e máximo, opacidade e cor nas opções da camada. Desligado por padrão, como o radar, porque baixa dados e cobre o mapa.
  - **Desenho:** a versão do MapLibre em uso (13.8.1) já tem a camada de cor por altitude (`ColorReliefLayer`, com `RasterDemSource`), que deve fazer o corte sem pintar bloco por bloco. Conferir o desenho e a leitura dos blocos Terrarium; se não servir, pintar os blocos no celular, como o PC faz. Mudar o corte não pode baixar os blocos de novo.
- **Melhor lugar para instalar um nó, como na versão PC** (29/12/2026: "melhor lugar para instalar nó como na versão pc").
  - **No PC** (Ferramentas > Melhor ponto para instalar nó; `best_points`, em `survey.py`): a pessoa desenha uma área no mapa, de 3 a 100 vértices e até 5.000 km². O PC examina cerca de 2.500 lugares dentro dela, refina em volta de cada topo e numera topos de morros diferentes, do mais alto para o mais baixo, de 1 a 50 (10 por padrão). Marca os que ficam na borda, onde o terreno pode continuar subindo para fora da área.
  - Para cada ponto: altitude, desnível, distância e direção até uma referência (centro da área, ponto do mapa ou nó), coordenadas para copiar e análise de enlace até a referência ou um nó. Áreas salvas com nome, CSV e PDF.
  - **No app:** não existe.
  - **Proposta:** a mesma busca, com desenho por toques no mapa: tocar cria um vértice, botões "Desfazer" e "Concluir", e vértices que podem ser arrastados. Atalho "Usar a área da tela" para não precisar desenhar. Resultado numerado no mapa e em lista, com "Analisar enlace" e "Abrir no app de mapas" em cada ponto. Áreas salvas, CSV e PDF numa segunda etapa.
  - **Limite a dizer na tela:** "melhor" quer dizer mais alto, sem prédios e árvores, e o app não sabe se há acesso, energia ou permissão no lugar.
- **Onde abrir e em que ordem fazer:** um menu "Ferramentas" no mapa, como no PC, com análise de enlace, melhor lugar e relevo com corte. Os três usam os mesmos blocos de relevo. Fazer primeiro os blocos, depois o relevo com corte, a análise de enlace e o melhor lugar, que depende dela.
- **Para os três itens de relevo:** baixar blocos conta ao servidor da Amazon a área vista e o endereço de internet do celular. Avisar no app, atualizar a política de privacidade e as declarações do Google Play antes do envio, e limitar o espaço guardado no celular.

## 0.5.0

Itens ditados pelo mantenedor em 27/12/2026 e versão pedida no mesmo dia ("gere nova versão android"). No código, PR 17. O levantamento de cada item está no histórico deste arquivo, antes deste texto.

- **Mensagens pendentes ao conectar.** Corrigido o defeito que perdia, no Meshtastic, parte do que o rádio guardou sem o app.
- **Nós ouvidos ao conectar.** A tela da conexão mostra quantos vieram do rádio e quantos não têm posição, com atalho para a aba Nós.
- **Mensagem que não sai.** Canal Meshtastic por até 6 horas, com o mesmo número de pacote; particular sem gastar os 8 envios quando o nó é ouvido; escrever sem rádio.
- **Mapeamento mais constante.** Sinal de teste a cada 30 segundos no máximo e de novo a cada passagem. A tela diz por que não está gravando e leva à economia de bateria.
- **Mapa de calor** como em um radar de chuva, na cobertura deste celular e na de todos. "Nada ouvido" não é mais gravado, enviado nem mostrado, e os testes sem resposta não são guardados.
- **Mapa:** "Todo o período" por padrão, todas as camadas ligadas menos o radar, e pacotes andando pelos trechos conhecidos.
- **Descobrir quem ouve o rádio** e, com toque longo, anunciar à rede.
- **Beacon automático**, ligado depois do aceite, a cada 15 minutos.
- **Apagar nós**, um ou vários, também do rádio.
- **Precisão da posição como distância** e **configurações prontas** do rádio.

Antes de publicar: o mapa e a política de privacidade no pt2vhf-site, PR 224. Sem o mapa novo no site, o app mostra toda a cobertura pública como "Menos confirmada".

Falta testar com rádio real:
- Mensagens guardadas no rádio, nas duas redes, e a volta da conexão sem duplicar.
- O reenvio em canal com o mesmo número: se o próprio rádio o aceita e se quem já recebeu não vê de novo.
- O mapeamento de carro: a linha "Modo ativo" da gravação, a tela apagada e quanto o canal fica ocupado com um sinal a cada 30 segundos.
- A escala do mapa de calor com dados reais.
- A descoberta e o anúncio nas duas redes, e o beacon parado por algumas horas.
- Apagar nós do rádio, um e muitos.
- Gravar cada configuração pronta.
- O mapa com milhares de nós e "Todo o período", e a animação em celular simples.

Fora desta etapa: Store & Forward do Meshtastic, MQTT, Mesh Gateway, reenvio em canal MeshCore e "ignorar" um nó.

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
