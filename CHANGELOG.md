# Changelog
## 3.0.1
- Restaura margens de 18 dp, áreas seguras, gradiente e cartões translúcidos da interface original.
- Restaura ícones de cadeado, reprodução, cópia, remoção e ações inferiores, sem sombras individuais.
- Indicador de conexão indeterminado; layout adaptável para telas estreitas e fontes ampliadas.
- Núcleo Rust e cliente Cloudflare inalterados.
## 3.0.0
- Substituição do núcleo Kotlin/NanoHTTPD pelo servidor Rust/Tokio/Axum.
- Catálogo persistente, migração de referências, controle de transferências e monitoramento do túnel em Rust.
- Interface com widgets Android e adaptadores JNI; preservado pacote, ícone e suporte ARM64.
- Build CI com testes Rust, lint Android, APK assinado para testes e SHA-256.
- Cloudflared oficial mantido como dependência externa.
