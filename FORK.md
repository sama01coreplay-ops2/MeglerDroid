# MeglerDroid — fork (Android 5.1.1 ARM32)

Espelho/fork público do [megler-w10m](https://github.com/Computershik73/megler-w10m)
(branch `megler`, base `dcb5267` / v0.1.0.1055) focado no **MeglerDroid**
(`app/MeglerDroid`): rodar apps feitos pro Android 14 num celular Android antigo,
começando pelo **Android 5.1.1 ARM32** (`armeabi-v7a`, sem root do aparelho).

O código do upstream (core, drivers, apps Windows/iOS) **não foi alterado** nas
versões atuais, exceto o necessário para buildar no Linux/CI — ver o histórico.

## Versões

| | branch | o que tem |
|---|---|---|
| **vanilla** | `megler` / `vanilla` | GUI nova em grade estilo BlackBox (tema escuro), PT-BR, e escolha de arquivo **com e sem SAF** (`DocumentsUI` ou browser interno). É a versão que já rodou num aparelho real. |
| **tweaked** | `tweaked` | tudo da vanilla **+ virtuais desligados por padrão**: depuração **ADB virtual** (off/USB/Wi-Fi, com diálogo de chave) e **root virtual estilo PHH `su`** (`bin/su` + `xbin/su`, daemon no processo do app). Shizuku virtual é trabalho futuro. |

Downloads na aba **Releases** (`MeglerDroid-vanilla-…-root.apk` e
`MeglerDroid-tweaked-…-root.apk`, ~111 MB, com o root Android 9 embutido).
Ambos usam o **mesmo nome de pacote** (`org.megler.droid`) e a **mesma
assinatura própria do fork** (SHA-256 `0E:6E:2D:B9:…:C0:90`): dá pra atualizar
uma versão por cima da outra mantendo os dados.

## Build

GitHub Actions (`.github/workflows/build-apk.yml`), toolchain pinada igual à do
upstream: NDK r21e, JDK 8, SDK build-tools 29.0.3 + platform android-30.
Dois jobs por versão: smoke sem root (`--no-root`) e completo com root
(o root vem do pacote ARM do release upstream v0.1.0.1055, extraído no CI).

Licença: a mesma do upstream, **GPL-3.0** (ver `LICENSE`).
