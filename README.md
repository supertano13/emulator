# WinEmu

App Android che avvia un’ISO di Windows con QEMU e mostra lo schermo tramite un client VNC integrato.

## Come ottenere l’APK (GitHub Actions)

1. Vai su **Actions**.
2. Seleziona il workflow **Build APK**.
3. Clicca **Run workflow** → **Run workflow**.
4. Quando finisce, scarica l'artifact **WinEmu-apk**.

Il workflow scarica anche i file Git LFS prima della compilazione.

## Motore QEMU (obbligatorio)

Il repository usa Git LFS per conservare i binari di grandi dimensioni. Il workflow deve quindi effettuare il checkout con `lfs: true`.

La libreria principale deve essere presente qui:

```
app/src/main/arm64-v8a/libqemu.so
```

Questa cartella è registrata in `app/build.gradle.kts` come directory di librerie native Android. Non spostare il file in un'altra cartella senza aggiornare anche la configurazione Gradle.

Le librerie di supporto vengono lette dagli asset:

```
app/src/main/assets/qemu-libs/
```

## BIOS / ROM di QEMU

Inserisci i file BIOS necessari in:

```
app/src/main/assets/qemu-data/
```

Ad esempio, a seconda della build di QEMU:
- `bios-256k.bin`
- `vgabios-stdvga.bin`
- `kvmvapic.bin`
- `linuxboot_dma.bin`

Verifica che i file provengano da una build compatibile e rispetta le relative licenze.

Dopo aver aggiunto o aggiornato i file, esegui un nuovo push o rilancia il workflow.
