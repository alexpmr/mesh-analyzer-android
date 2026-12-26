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
  - Esmaecido (40%): no PC, nó que não respondeu a 2 ou mais checagens de presença nem transmitiu desde a última. O Android não faz essas checagens: definir o critério ao implementar.
  - Hoje o Android usa a cor para outra coisa (laranja: seu rádio; azul: por rádio; roxo: MQTT). Definir como mostrar o próprio rádio e o MQTT, e atualizar o texto de "Ver no mapa".
- **Mapa: deixar só o mapa** ("tirar a parte inferior que mostra o texto sobre a cobertura. Deixar só o mapa mesmo"). O painel de baixo também tem Parar/Iniciar, Escolher rádio, o aviso do estado da conexão e o "Mais" (Meu sinal, Minhas estatísticas, Histórico, trocar rádio, versão e marca registrada): ao tirá-lo, achar outro lugar para eles.
