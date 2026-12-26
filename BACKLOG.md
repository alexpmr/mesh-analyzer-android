# Backlog — PT2VHF Mesh Analyzer para Android

Issue da v0.1: https://github.com/alexpmr/mesh-analyzer-android/issues/1

## v0.1 — mapa, mensagens e mapeamento de cobertura

No código: nós, enlaces, tráfego e mensagens; mapeamento do PT2VHF Mesh Mapper; envio com `client: "mesh-android"`; tela de abertura igual à da versão Windows.

Pendente antes de publicar:
- Testar com rádio real: Bluetooth e cabo, NodeDB, receber e enviar em canal e conversa direta, medições no mapa público.
- Site: campo `client` no envio (PR 206 do PT2VHF-Site) publicado antes da primeira versão do app.
- Site: produto do app no `update.php` e no `updates.json`. O app consulta `product=meshanalyzer`; os outros apps Android do site usam `aprs-android` e `sat-android`, então vale decidir o nome antes de criar.
- Site: política de privacidade que cite o Mesh Analyzer (PR 208 do PT2VHF-Site), em `/privacidade-meshanalyzer`, que o app já abre.
- Google Play: app criado em 25/12/2026 (`com.pt2vhf.meshanalyzer`), com a lista de testadores ligada ao teste interno. Faltam a chave de upload nos segredos `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` e `ANDROID_KEY_PASSWORD`, o AAB do workflow "Pacote do Google Play" e a ficha do app.

## Próxima versão

- **Consultar nós pela rede** (escolhido pelo mantenedor em 26/12/2026): nos detalhes do nó, pedir rota (traceroute), telemetria e posição, com a resposta na tela. No código; **falta testar com rádio real**.

Só registrados, a pedido do mantenedor em 26/12/2026; não implementar até o pedido de versão nova:

- **Mapa: ícones conforme o tipo do nó** ("usar ícones dependendo do tipo do nó"). O mantenedor vai mandar uma imagem de exemplo.
- **Mapa: deixar só o mapa** ("tirar a parte inferior que mostra o texto sobre a cobertura. Deixar só o mapa mesmo"). O painel de baixo também tem Parar/Iniciar, Escolher rádio, o aviso do estado da conexão e o "Mais" (Meu sinal, Minhas estatísticas, Histórico, trocar rádio, versão e marca registrada): ao tirá-lo, achar outro lugar para eles.
