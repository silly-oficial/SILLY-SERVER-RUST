# Validação da versão 2.0.0

- Gradle compilou o APK debug ARM64. Testes JVM cobrem GET, HEAD, OPTIONS,
  CORS, Range, 206, 416, leitura acima de 4 GiB, desconexão,
  concorrência e captura do endereço do túnel.
- Reprodução real de um MP4 H.264/AAC a partir de 8 segundos com FFmpeg;
  um trecho de 200.000 bytes coincidiu com a fonte.
- O cloudflared incluído é um ELF PIE AArch64 para Android 31, com
  `/system/bin/linker64` e segmentos alinhados a 16 KiB.
- Em Linux, a tentativa de abrir um Quick Tunnel encontrou conexão recusada
  com a API Cloudflare. A tentativa via proxy do ambiente retornou HTTP 403.
  O fluxo público e a execução do processo em um Galaxy não foram validados.
- A concessão persistente de permissão pelo seletor Android e a operação
  longa com tela apagada precisam ser testadas no aparelho físico.
