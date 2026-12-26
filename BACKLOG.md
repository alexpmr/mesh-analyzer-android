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
