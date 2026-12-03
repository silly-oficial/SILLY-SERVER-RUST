# Silly Server

Aplicativo Android ARM64 que compartilha arquivos MP4 por HTTPS. Selecione
**Adicionar MP4**, escolha arquivos no seletor do Android e toque em
**Iniciar Servidor**. Quando aparecer **Online**, use **Copiar Link MP4**
ao lado de um arquivo. Cole o endereço em um navegador ou player que aceite MP4.

O app guarda somente a referência e o nome de cada vídeo. A leitura é feita
diretamente pelo Android com acesso persistente ao documento. Se o arquivo for
movido, apagado ou ficar inacessível, selecione-o de novo. Alguns provedores
remotos entregam somente um fluxo sequencial, que não permite seek. Nesses
casos, selecione o MP4 salvo no aparelho pelo seletor **Arquivos**.

## Túnel

O app usa um Quick Tunnel da Cloudflare, sem conta, com um endereço HTTPS
temporário. Ao parar ou reiniciar o túnel, os links anteriores deixam de
funcionar. Qualquer pessoa com um link ativo pode assistir. Mantenha o Galaxy
ligado e conectado. A notificação do serviço oferece o comando **Parar**.

Quick Tunnels são destinados a testes e desenvolvimento, têm limite de 200
requisições em andamento e não têm garantia de disponibilidade. O servidor
local limita a seis leituras simultâneas. A rede precisa alcançar o serviço
da Cloudflare por HTTPS e permitir a conexão do túnel em TCP 7844. A
disponibilidade com a tela apagada depende das regras de energia do Android
e da Samsung.

Uma atualização de uma versão anterior deixa a lista nova vazia. Selecione os
MP4 originais. O app não apaga os vídeos gerenciados pelas versões antigas.

## Build local

Use JDK 17 ou 21, Go 1.27.4, Android SDK 36 e NDK r28c em Linux x86-64.
Com `ANDROID_HOME` configurado:

```sh
./scripts/build-cloudflared.sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

O APK debug ARM64 fica em `app/build/outputs/apk/debug/app-debug.apk`. O
`cloudflared` é compilado a partir do código oficial verificado pelo SHA-256
e entregue como executável nativo extraível no APK. O serviço HTTP escuta
somente em `127.0.0.1` e o túnel confirma a conexão com uma requisição HTTPS
antes de exibir o endereço público.

[Documentação de Quick Tunnels](https://developers.cloudflare.com/cloudflare-one/networks/connectors/cloudflare-tunnel/do-more-with-tunnels/trycloudflare/)

## Contagem de espectadores

**Transferências em andamento** conta as respostas MP4 que estão enviando
dados e aplica o limite configurado. O player pode continuar exibindo vídeo
do buffer depois que uma resposta termina.

**Espectadores recentes** estima os clientes que receberam dados de vídeo nos
últimos 90 segundos. Requisições Range do mesmo endereço IP e agente do player
contam uma vez. Pessoas com a mesma combinação podem aparecer como um único
espectador. A contagem é mantida em memória e termina com o servidor.

No GitHub, o workflow **Silly Server Android** compila o cloudflared, executa
os testes e anexa o APK ARM64 direto a um rascunho em **Releases**.
