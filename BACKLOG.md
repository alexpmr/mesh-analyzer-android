# Backlog — PT2VHF Mesh Analyzer para Android

## v0.1 — mapa, mensagens e mapeamento de cobertura

Issue: https://github.com/alexpmr/mesh-analyzer-android/issues/1

Feito no código (ver CHANGELOG):
- Base do PT2VHF Mesh Mapper (Kotlin, Compose, MapLibre, SDK do Meshtastic), com pacote `com.pt2vhf.meshanalyzer`.
- Nós do rádio no mapa; aba Mensagens com canais e conversas diretas; envio de texto.
- Envio das medições com `client: "mesh-android"` (precisa do campo `client` no site, PR do PT2VHF-Site).
- Tela de abertura igual à da versão Windows, com o mesmo banner.

Pendente antes de publicar:
- Testar com rádio real: conexão por Bluetooth e cabo, chegada do NodeDB, receber e enviar em canal e conversa direta, medições no mapa público.
- Site: produto `mesh-android` no `update.php` e no `updates.json`, com o bloco `play` quando houver versão aprovada na loja.
- Site: política de privacidade que cite o Mesh Analyzer (hoje o app aponta para `privacidade-meshmapper`).
- Google Play: ficha nova do app, chave de upload e workflow do AAB (os segredos são cadastrados pelo dono do repositório).

## Próximas fases

Recursos da versão Windows que ainda não estão aqui, a priorizar: saúde dos repetidores, tráfego, telemetria, traceroute, configuração do rádio.
