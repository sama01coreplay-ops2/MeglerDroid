# Arm64 on arm32 host — experiment

This test attempts to execute an AArch64 (arm64) binary on an arm32 host using QEMU user-mode emulation.

## Setup no container (host aarch64)

- Cross-compilers instalados: `gcc-arm-linux-gnueabi`, `gcc-aarch64-linux-gnu`, `qemu-user`.
- Binários compilados:
  - `hello32-arm`: ARM 32‑bit estático.
  - `hello64-arm64`: AArch64 64‑bit estático.
  - `run_arm64_from_arm32`: programa ARM que chama `execve("./hello64-arm64", ...)` e imprime o código de retorno.

##Experimento 1 — qemu-arm (sem rootfs)

```
qemu-arm ./hello64-arm64
```
Resultado: `"hello from arm64"` (sucesso) — o host subjacente é aarch64, então o QEMU passa a execução ao kernel nativo.

##Experimento 2 — qemu-arm com rootfs arm32

```
qemu-arm -L /usr/arm-linux-gnueabi ./hello64-arm64
```
Resultado:
```
qemu-arm: /tmp/opencode/arm64test/hello64-arm64: Invalid ELF image for this architecture
EXIT=255
```
Confirma que em um host arm32 (ou simulando-o com rootfs arm32) o binário aarch64 **não é executável** — o carregador do QEMU rejeita por mismatch de `ELF machine type` (`EM_AARCH64` vs `EM_ARM`).

##Conclusão

Nem a tradução dinâmica de blocos do QEMUuser-mode contorna a barreira de ABI/arquitetura do Android nem a rejeição de execução de binários `aarch64` em ambiente `arm`. O Android bloqueia a instalação/ABI mismatch de APKs que contenham apenas `arm64-v8a` em dispositivos `armeabi-v7a`.

##Próximos passos

- Manter este teste como parte do branch `arm64-experiment` no repo público.
- Explorar, em issues futuras, mecanismos de tradução a nível de sistema (binfmt_misc com QEMU configurado para o host arm32) — embora a barreira de ELF machine type permaneça.