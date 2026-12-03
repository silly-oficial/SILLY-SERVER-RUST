# Changelog
## 3.0.4
- Barra inferior integrada ao estilo dos cartões, ícones vetoriais centralizados e sombras leves.
- Aviso de bateria atualizado ao retornar dos ajustes e durante uso; opção explícita de ocultar para aparelhos com ajustes próprios.
- Textos simples na interface e nas notificações, sem alterar a contagem real de envios ou o núcleo Rust.
## 3.0.3
- Corrige a causa comprovada do crash de abertura: PhoneWindow.getInsetsController() antes da criação do DecorView (NullPointerException em MainActivity.onCreate, reproduzida no emulador Android 36).
- Aplica a aparência das barras do sistema somente em views anexadas à janela e mantém as margens de segurança.
- Mantém as otimizações de streaming Rust e o túnel da versão 3.0.2.
## 3.0.2
- Inicialização JNI protegida; catálogo existente não é regravado na abertura; erros não encerram a interface.
- Substitui classes de interface personalizadas por widgets Android, preservando ícones, cartões, progresso e margens.
- Streaming com buffers explícitos de 64 KiB, limite de 2 workers/6 threads bloqueantes e 8 aberturas pendentes.
- Identificadores de espectadores compactos, sem clones por atualização; serviço consulta estado reduzido.
- Testes de Range grande, cancelamento, limites de memória por bloco e fila de abertura.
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
