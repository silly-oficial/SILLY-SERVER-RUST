# Validação 3.0.2
- CI de host: HTTP 200/206/416, HEAD/OPTIONS/CORS, limites de transmissões, blocos de até 64 KiB, arquivo esparso de 5 GB, cancelamento, deduplicação de espectadores e limite de aberturas.
- CI Android: lint, build ARM64, assinatura e checksum. Job adicional x86_64 em emulador Android 36 verifica abertura limpa, abertura após reinício, interface visível e abertura com catálogo inválido sem apagar o catálogo.
- Conferir as conclusões das respectivas execuções no GitHub Actions. Este documento descreve o plano, não declara resultados.
- Ainda requer teste em aparelho ARM64 físico e túnel real, incluindo estabilidade térmica, memória RSS/PSS, rede móvel, seleção SAF, reprodução e tela apagada. Não há benchmark de RAM real.
