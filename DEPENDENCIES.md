# Dependências
Rust: Axum, Tokio, Tokio Util, Futures Util, Async Stream, Serde, Serde JSON, UUID, Regex e JNI (Android). Dependências de testes: Tower e Tempfile. Cargo resolve as versões e o workflow armazena Cargo.lock como artefato.
Android: SDK 36, AGP 8.11.1, Gradle 8.13 e APIs do sistema. Não utiliza bibliotecas AndroidX, Compose ou NanoHTTPD.
Cloudflare: cloudflared oficial, versão e checksum fixados em scripts/build-cloudflared.sh. Licença original em app/src/main/assets/cloudflared-LICENSE.txt.
