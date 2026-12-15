# WinEmu

App Android che avvia un’ISO di Windows con QEMU e mostra lo schermo tramite un client VNC integrato.

## Come ottenere l’APK (GitHub Actions)

1. Vai su **Actions**
2. Seleziona il workflow **Build APK**
3. Clicca **Run workflow** → **Run workflow**
4. Quando finisce, scarica l’artifact **WinEmu-apk**

## Cosa manca per far funzionare Windows

L’APK viene generato anche senza questi file, ma **non potrà avviare la VM**.

### 1. Motore QEMU (obbligatorio)
Copia in:
```
app/src/main/jniLibs/arm64-v8a/
```
- `libqemu.so` (il binario `qemu-system-x86_64` rinominato)
- eventuali altre librerie `.so` (glib, pixman, zlib, libc++…)

### 2. BIOS / ROM di QEMU
Copia in:
```
app/src/main/assets/qemu-data/
```
almeno:
- `bios-256k.bin`
- `vgabios-stdvga.bin`
- `kvmvapic.bin`
- `linuxboot_dma.bin`

Puoi ricavarli da progetti open source (Termux, Limbo, Vectras) rispettando la licenza GPL di QEMU.

Dopo aver aggiunto i file, fai un nuovo push o rilancia il workflow per ottenere un APK completo.
