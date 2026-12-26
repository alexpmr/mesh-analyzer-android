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

Registrados a pedido do mantenedor em 26/12/2026, que no mesmo dia pediu a versão ("implemente e suba para o play"):

- **Toque longo em um nó, com opção de mudar o apelido** ("long press sobre um nó, permitir também alterar seu nome (apelido)").
  - Interpretação: é o apelido local, salvo só neste celular, sem mudar o nome do nó na rede.
  - O apelido já existe na 0.1.2, mas só pelos detalhes do nó (toque simples, "Dar um apelido" ou "Mudar o apelido"). Falta o atalho pelo toque longo.
  - Sugestão: um menu com Mudar o apelido, Favoritar, Mensagem, Ver no mapa e as perguntas ao nó, igual na aba Nós e nos marcadores do mapa.
- **Trace route com resultado amigável e caminhos no mapa** ("no trace route, mostrar o resultado de forma amigável, com opção de mostrar no mapa os caminhos como no mesh monitor").
  - Hoje os detalhes do nó mostram a ida e a volta em duas linhas de texto, com o SNR de cada salto (`Questions.kt`). A camada "Rotas e gargalos" desenha todas as rotas ouvidas, não uma escolhida.
  - Referência, lida como o projeto MeshMonitor: na [documentação](https://meshmonitor.org/features/maps.html), "Show on Map" mostra o caminho com o SNR de cada salto; nos [detalhes do nó](https://meshmonitor.org/features/settings.html#traceroute-path), setas ligam os nós, com a ida em cima e a volta embaixo, tracejada.
  - Sugestão para o resultado: os nós em sequência, com nome, seta e SNR colorido pela qualidade, a ida e a volta separadas, e o número de saltos.
  - Sugestão para o mapa: botão "Ver no mapa" que enquadra e destaca só aquela rota, ida contínua e volta tracejada, lado a lado quando usam o mesmo trecho, com setas e SNR, e um botão para limpar.
  - Um nó sem posição não tem onde ser desenhado: avisar quais faltam e não ligar os vizinhos dele como se o enlace fosse direto. Dizer quando a volta não foi informada.
- **Mais paciência ao enviar mensagem** ("mais paciência ao enviar uma mensagem, persistindo mais não seguir por rf no momento").
  - Interpretação: se a mensagem não sai por RF na hora, o app insiste mais antes de mostrar falha.
  - Hoje, em conversa particular: sem confirmação em 3 minutos, ou com erro que pode passar, a mensagem fica "esperando o nó voltar" e vai de novo quando o destinatário é ouvido, com 5 minutos de descanso depois de uma tentativa que falhou, até 5 envios ou 24 horas. O app só insiste quando ouve o nó, nunca por tempo.
  - Hoje, em canal: não há nova tentativa. Se o rádio recusa, não aceita em 30 segundos ou não ouve ninguém repetir, aparece o `!` e resta Reenviar à mão.
  - Sugestão para o que mudaria: tentar de novo também por tempo, com intervalos crescentes, mesmo sem ouvir o destinatário; insistir no canal quando o rádio recusar ou estiver ocupado; esperar o canal livre; e mostrar "tentando de novo" em vez de falha enquanto houver tentativas.
  - Cuidados: cada envio sai com número novo, então insistir quando só a confirmação se perdeu duplica a mensagem; no canal, onde ninguém confirma, o risco é maior, e por isso a sugestão é repetir só o que o rádio não chegou a transmitir. Manter um teto de envios e parar com o canal ocupado, para não encher a rede.
  - Adotado, pois o mantenedor pediu a versão sem responder sobre canais: em canal, repetir só o que o rádio não chegou a transmitir.
- **Área para configurar o dispositivo** ("uma área para configurar o dispositivo. Irá baixar todas as configurações e ao salvar, irá salvar tudo no lora").
  - Interpretação: "salvar tudo no lora" é gravar no rádio LoRa conectado ao app, por USB ou Bluetooth. Configurar outros nós à distância, pela rede, fica fora.
  - Sugestão: ao abrir, ler do rádio todas as configurações (nome, LoRa, dispositivo, posição, energia, rede, tela, Bluetooth, canais e módulos) e mostrar por grupo; editar tudo e gravar de uma vez com um só "Salvar", mostrando antes o que mudou.
  - Referência na versão PC: `device_config.py` (campos, limites e recusa se a configuração mudou desde a leitura) e `radio_backup.py` (gravação em transação e cópia de segurança).
  - Cuidados: o rádio pode reiniciar ao gravar, então reconectar, ler de novo e só então dizer que salvou; se falhar no meio, dizer o que foi e o que não foi gravado; confirmar antes de mudar região, canais ou Bluetooth, que podem tirar o rádio da rede ou cortar a conexão; não mostrar senhas nem chaves.
  - A conferir antes de implementar: o que a biblioteca do Meshtastic usada no app permite ler e gravar.
- **Ao entrar, fechar o app Meshtastic se estiver aberto** ("ao entrar, fechar o app meshtastic se estiver aberto").
  - Interpretação: o objetivo é liberar o rádio, que o app Meshtastic pode estar ocupando.
  - Limite do Android: um app comum não consegue encerrar outro. Desde o Android 14, `killBackgroundProcesses` só vale para o próprio app, e o Google pede para não tentar isso nem em versões antigas ([documentação](https://developer.android.com/about/versions/14/behavior-changes-all#kill-own-background-processes)).
  - Hoje, na lista de rádios, o app já mostra "Em uso por outro app deste celular" quando o rádio está conectado por Bluetooth. No cabo USB não há esse aviso.
  - Forma escolhida pelo mantenedor em 26/12/2026 ("de acordo"): ao entrar, se o rádio estiver em uso, avisar e oferecer um botão que abre a tela do Meshtastic nas configurações do Android, onde o usuário toca em "Forçar parada"; na volta, conectar sozinho.
  - Cuidado: o Android não diz qual app está usando o rádio, então o aviso deve dizer que "pode ser" o Meshtastic, e só oferecer o botão se ele estiver instalado.
- **Cobertura como mapa de calor** ("mapa de cobertura, transformar em um mapa de calor ao invés de vários círculos. mesmo que transborde um pouco").
  - Interpretação: "transborde" é a mancha de calor poder passar um pouco da área realmente medida.
  - Hoje a cobertura deste celular (quadrados de uns 55 m) e a de todos (áreas de uns 110 m) são desenhadas com um círculo por ponto, na cor da qualidade do sinal (`CoverageMap.kt`).
  - Sugestão: manchas contínuas nas duas, mantendo as cores de forte, médio e fraco.
  - Cuidado: o mapa de calor pronto do MapLibre pinta pela quantidade de pontos, então muitos pontos fracos juntos pareceriam sinal forte. A cor deve vir da qualidade do sinal, não da quantidade de medições.
  - Cuidado: os lugares sem sinal não podem ser somados ao calor nem encobertos pela mancha dos vizinhos. O transbordo deve ser pequeno e só no desenho: os dados e o que é enviado ao servidor não mudam.
  - Manter por cima a marca dos lugares onde este rádio também foi ouvido.
- **Avisos da rede** (trazido do PC). Notificar favorito calado, bateria baixa, canal congestionado e citação do seu nome. Base no PC: `alerts.py` (calado há 6 h, bateria abaixo de 20%, canal acima de 30%; um aviso por problema, que só se repete depois de resolvido). Telegram e e-mail ficam fora.
- **Análise de enlace** (trazido do PC). Relevo, zona de Fresnel e sinal estimado de onde o celular está até um nó. Base no PC: `terrain_profile` em `insights.py`. O relevo vem da internet: o serviço recebe os pontos do caminho, então isso só acontece quando a pessoa pede e precisa estar na política de privacidade.
- **Cópia de segurança** (trazido do PC). Exportar e restaurar conversas, apelidos, favoritos, cobertura e configurações num arquivo. Base no PC: `backup.py`. O arquivo tem mensagens e locais: avisar antes de exportar.
- **Gráficos de cada nó** (trazido do PC). Bateria, tensão, SNR e uso do canal ao longo do tempo, a partir dos pacotes guardados. Base no PC: `node_timeline` em `insights.py`.
- **Saúde dos repetidores** (trazido do PC). Disponibilidade, bateria e rotas que passam por cada um. Só vale para as horas em que o celular esteve ouvindo, e a tela deve dizer isso. Base no PC: `repeaters` em `insights.py`.
- **Resposta automática a "teste"** (trazido do PC). Devolver SNR, RSSI e saltos a quem chamou, com limite por hora e pausa por remetente. Transmite, então vem desligada. Base no PC: `msgauto.py`.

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

## A decidir

- **Suporte a rádios MeshCore** (a decidir pelo mantenedor). O app só fala Meshtastic: sem isso, um rádio MeshCore na lista não conecta. O PC usa o protocolo Companion (`meshcore_driver.py`, `meshcore_data.py`), que teria de ser feito em Kotlin para o Bluetooth e o cabo; é um trabalho grande, à parte. Até lá, o app mostra o rádio MeshCore marcado, sem deixar escolher. Se for feito, valem também as opções de MeshCore do menu Ver.
- **Contar ao mapa público que o rádio foi ouvido.** Hoje isso fica só no celular. Exige mudar o `meshmapper_upload.php` e a política.
