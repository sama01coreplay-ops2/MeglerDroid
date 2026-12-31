# Emulação de tradução avançada (Unicorn Engine) — tentativa

Ambiente: host aarch64 (container), Python 3 + `python3-unicorn` (2.0.1).

## O que foi tentado

1. **AArch64 em modo AArch64 (tradutor correto)**
   - Bytes AArch64: `mov x0,#42; mov x8,#93 (exit); svc #0`
   - Resultado: Unicorn executou, capturou `SVC` (intno=2), `x0=42 x8=93` — **execução correta** do código arm64.

2. **Mesmos bytes AArch64 interpretados como ARM32 (simula host arm32 sem tradutor)**
   - Mesmo código alimentado ao motor `UC_ARCH_ARM / UC_MODE_ARM`.
   - Resultado: `UcError: Invalid memory write (UC_ERR_WRITE_UNMAPPED)`, PC/R0 corrompidos — **falha**, porque o decodificador ARM32 interpreta bytes AArch64 como instruções ARM32 inválidas/sem sentido.

3. **Tradução válida de função AArch64 (add/ret) em modo AArch64**
   - `add x0,x0,x1; ret` com `x0=7,x1=35` → `x0=42` — confirma que o motor traduz/exec AArch64 corretamente quando o modo bate.

## Conclusão

- O **Unicorn** consegue fazer tradução/emulação de instruções AArch64 (JIT/interpretador por bloco), o que prova que a tradução de ISA é tecnicamente possível em user-space.
- Porém, para "rodar apps arm64 em host arm32" de verdade é preciso: (a) um tradutor AArch64→ARM32 (ou um emulador AArch64) rodando *no* host arm32, (b) mapeamento de syscalls/ABI Android (bionic) e loader ELF AArch64, (c) ponte para libs/framework do guest. O Unicorn sozinho não carrega ELF Android nem traduz syscalls.
- No fork (MeglerDroid), a base já existente é o core/guest (tradutor de instruções próprio) + `tools/arm64-translation` (Dynarmic probe, hoje direcionado a Windows x64). Portar um tradutor AArch64 funcional para host arm32 Android (e integrar ao dvm/loader) é trabalho grande, não só um "engine swap".
- Portanto: **emulação por tradução avançada é viável em princípio** (demonstrada aqui com Unicorn), mas **rodar apps Android arm64 reais em host arm32 continua bloqueado** sem o loader+syscall+ABI bridge completo.
