# SILLY SERVER — Android / Rust

Servidor MP4 Android ARM64 (Android 12+, API 31). Selecione **Adicionar MP4**, escolha um ou vários vídeos e pressione **Iniciar Servidor**. Quando o túnel HTTPS estiver Online, copie o link de um vídeo para reproduzi-lo em um navegador ou player compatível. O link é público para qualquer pessoa que o conheça e expira ao parar/reiniciar o túnel. Nenhum MP4 é copiado para o aplicativo.

## Arquitetura

- Rust: HTTP assíncrono Axum/Tokio, streaming de 64 KiB com contrapressão, arquivos de 64 bits, GET/HEAD/OPTIONS, Range 206/416, CORS, capacidade de 1–32 transferências, espectadores por IP/agente durante 90 s, catálogo e configuração persistentes, supervisão e reconexão do túnel.
- JNI: adaptadores Java para Activity, widgets Android, Storage Access Framework (permissão persistente e transferência de descritor), foreground service, notificações, wake locks, área de transferência e verificação HTTPS com a cadeia de confiança do Android. Sem Kotlin, Compose, NanoHTTPD ou WebView.
- Cloudflare: cliente oficial cloudflared (dependência externa escrita em Go, não reimplementada); permanece o protocolo HTTP/2 e Quick Tunnel sem conta. O servidor local escuta apenas em 127.0.0.1 e verifica um token aleatório via HTTPS antes de publicar links.
- Identificador de pacote mantido: baby.silly.server. O catálogo migra referências e IDs numéricos/UUID de versões anteriores na primeira execução; não apaga vídeos originais. Atualizações Android exigem a mesma chave de assinatura.

Os provedores de armazenamento precisam permitir seek; arquivos vazios ou indisponíveis não são servidos. A notificação permite parar o serviço. Configure exceção de bateria se necessário. Quick Tunnels são destinados a testes/desenvolvimento, têm disponibilidade não garantida e exigem rede capaz de alcançar a Cloudflare via TCP 7844. Espectadores recentes são uma estimativa, não número de pessoas únicas.

## Build

Linux x86-64, JDK 17/21, Rust stable, SDK Android 36, NDK 28.2.13676358 e Go 1.27.4 (cliente oficial). Configure ANDROID_HOME, instale as ferramentas e execute:

```sh
cd rust && cargo test --all-targets && cd ..
./scripts/build-rust.sh
./scripts/build-cloudflared.sh
./gradlew :app:lintDebug :app:assembleDebug
```

O GitHub Actions verifica os testes, compila as duas bibliotecas nativas, executa lint, monta e verifica a assinatura do APK ARM64 e disponibiliza o APK e SHA-256 em **Actions → SILLY SERVER-APK**. Na main, uma execução bem-sucedida também anexa o APK a uma Release em rascunho.

APK local: app/build/outputs/apk/debug/app-debug.apk. A assinatura debug serve para instalação/teste, não distribuição na Play Store.

## Validação

Os testes automatizados cobrem Range completo e parcial, HEAD, OPTIONS, CORS, rejeição de métodos e IDs, limite de transmissões, cancelamento de corpo, espectadores e arquivos esparsos acima de 4 GB. É necessário testar num aparelho Android ARM64 o seletor, a migração, o funcionamento com a tela apagada e o Quick Tunnel real. Não foram medidos ganhos de desempenho.
