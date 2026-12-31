# MeglerDroid — beta (arm64 em host arm32)

## Objetivo

Versão de tentativa de rodar aplicativos Android de arquitetura **arm64/aarch64** em um **host arm32** (ARM 32‑bit), tal como o Android 5.1.1 ARM32 que este fork pretende apoiar.

## Experimento realizado no container de desenvolvimento (host aarch64)

Para demonstrar a arquitetura envolvida, compilamos dois binários estáticos:

- `hello32-arm`: binário ARM 32‑bit compilado com `arm-linux-gnueabi-gcc -static`.
- `hello64-arm64`: binário AArch64 64‑bit compilado com `aarch64-linux-gnu-gcc -static`.

Também criamos um pequeno programa em C para arquitetura ARM que chama `execve("./hello64-arm64", ...)` e imprime o código de retorno/erro.

O programa de teste foi executado sob **qemu‑arm** (emulação de usuário ARM) no container (cuja CPU real é aarch64). Como o host subjacente é aarch64, o `execve` do binário arm64 **teve sucesso** e imprimiu `"hello from arm64"`. Isso ocorre porque o QEMU user‑mode, ao encontrar um pedido de execve para um binário cujo formato não coincide com a arquitetura convidada, pode passar a execução diretamente ao kernel do host, que é capaz de executar binários aarch64 nativamente.

## Resultado esperado em um host arm32 real

Em um dispositivo Android 5.1.1 com arquitetura **arm32** (ARMv7‑A, `armeabi-v7a`):

- Um APK que contém apenas a ABI **arm64‑v8a** **não será instalado**; o instalador do Android rejeita o pacote por não haver compatibilidade de ABI.
- O native library `libmegler.so` arm64‑v8a não pode ser carregado; o app apresenta erro "Unfortunately, MeglerDroid has stopped" ou não inicia.
- A única forma de o app rodar em um dispositivo arm32 é mediante um APK multi‑ABI que inclua **armeabi-v7a** (a ABI nativa do dispositivo) **e** opcionalmente arm64‑v8a (para dispositivos arm64). Nesse caso, o Android escolhe a ABI compatível.

## Experimento com qemu-arm e rootfs arm32

Para simular um host arm32 real, utilizamos `qemu-arm` com o flag `-L` apontando para a raíz do sysroot arm32 (`/usr/arm-linux-gnueabi`):

```
qemu-arm -L /usr/arm-linux-gnueabi ./hello64-arm64
```

Resultado:

```
qemu-arm: /tmp/opencode/arm64test/hello64-arm64: Invalid ELF image for this architecture
EXIT=255
```

Isso confirma que, em um host arm32 genuíno (ou emulando-o com qemu-arm + rootfs arm), um binário aarch64 **não é executável** — o sistema operacional/receptáculo rejeita por mismatch de ELF machine type (`EM_AARCH64` vs `EM_ARM`).

## Conclusão

A tentativa de rodar código arm64 em um host arm32 falha na prática: o Android rejeita a instalação/ABI mismatch, e em um ambiente Linux simulado com `qemu-arm -L` o `execve` do binário aarch64 falha com "Invalid ELF image for this architecture". A versão **beta** deste fork serve como documento dessa limitação e como ponto de partida para futuras tentativas (por exemplo, via tradução dinâmica ou emulação de nível superior), mas a arquitetura host‑convidada permanece como barreira fundamental.

## Próximos passos

- Manter o `beta` como uma versão separada no repo público, ao lado de `vanilla` e `tweaked`.
- Explorar, em issues futuras, mecanismos de tradução de instruções (Dynarmic, QEMU user‑mode with binfmt) para posiblemente reduzir o overhead, mas a barreira de ABI do Android persiste.