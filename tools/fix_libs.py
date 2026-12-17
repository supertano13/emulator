#!/usr/bin/env python3
"""
Sistema le librerie di QEMU prima della build dell'APK.

Uso: fix_libs.py <libqemu.so> <cartella qemu-libs> [percorso NDK]

1. Crea gli alias mancanti: se una libreria ha SONAME "libopus.so" ma il file si chiama
   "libopus.so.0", crea anche "libopus.so" (il linker Android cerca il nome esatto).
2. Controlla tutte le dipendenze raggiungibili da libqemu.so.
3. Per ogni libreria ancora mancante (es. gstreamer/openssl, tirate dentro da spice):
   - libc++_shared.so viene copiata dall'NDK;
   - le altre vengono sostituite da una libreria "finta" che esporta solo i simboli
     che servono per caricare QEMU (funzioni vuote). Va bene per audio/spice, che
     la VM non usa; non va bene per funzioni che QEMU userebbe davvero.
"""
import os, re, shutil, subprocess, sys

IDENT = re.compile(r'^[A-Za-z_][A-Za-z0-9_]*$')


def run(cmd):
    return subprocess.run(cmd, capture_output=True, text=True).stdout


def is_elf(path):
    with open(path, 'rb') as f:
        return f.read(4) == b'\x7fELF'


def dyn_info(path):
    needed, soname = [], None
    for l in run(['readelf', '-W', '-d', path]).splitlines():
        m = re.search(r'\(NEEDED\)\s+Shared library: \[(.+)\]', l)
        if m: needed.append(m.group(1))
        m = re.search(r'\(SONAME\)\s+Library soname: \[(.+)\]', l)
        if m: soname = m.group(1)
    return needed, soname


def dyn_syms(path):
    defined, undefined = set(), set()
    for l in run(['readelf', '-W', '--dyn-syms', path]).splitlines():
        p = l.split()
        if len(p) < 8 or not p[0].rstrip(':').isdigit():
            continue
        bind, ndx, name = p[4], p[6], p[7].split('@')[0]
        if not name:
            continue
        if ndx == 'UND':
            if bind != 'WEAK':
                undefined.add(name)
        else:
            defined.add(name)
    return defined, undefined


def main():
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    root, libdir = sys.argv[1], sys.argv[2]
    ndk = sys.argv[3] if len(sys.argv) > 3 else ''
    dry = os.environ.get('DRY_RUN') == '1'

    if not os.path.isfile(root) or not is_elf(root):
        sys.exit(f'ERRORE: {root} non è un binario ELF (puntatore Git LFS?)')

    # --- 0. controllo puntatori LFS ---
    files = {f for f in os.listdir(libdir) if os.path.isfile(os.path.join(libdir, f)) and not f.startswith('.')}
    bad = [f for f in files if not is_elf(os.path.join(libdir, f))]
    lfs = [f for f in bad if open(os.path.join(libdir, f), 'rb').read(60).startswith(b'version https://git-lfs')]
    if lfs:
        sys.exit('ERRORE: puntatori Git LFS non scaricati (checkout senza lfs: true): ' + ', '.join(sorted(lfs)[:5]))
    for f in bad:
        files.discard(f)
        print(f'avviso: {f} non è un ELF, ignorato')

    cc = os.environ.get('CC') or (os.path.join(ndk, 'toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android26-clang') if ndk else '')
    tmp = '/tmp/stubs'
    os.makedirs(tmp, exist_ok=True)

    def build_stub(name, syms):
        src = os.path.join(tmp, name + '.c')
        with open(src, 'w') as f:
            f.write('\n'.join(f'__attribute__((visibility("default"),used)) long {x}(void){{return 0;}}' for x in syms) + '\n')
        out = os.path.join(tmp, name)
        if dry:
            return out
        if not cc:
            sys.exit("ERRORE: compilatore non trovato (serve l'NDK o la variabile CC)")
        r = subprocess.run([cc, '-shared', '-nostdlib', '-fPIC', '-fvisibility=default', '-fno-builtin', '-w',
                            '-Wl,-soname,' + name, '-Wl,-z,max-page-size=16384', '-o', out, src],
                           capture_output=True, text=True)
        if r.returncode != 0:
            sys.exit('ERRORE compilando lo stub ' + name + ':\n' + r.stderr)
        return out

    # --- 1. alias per SONAME ---
    for f in sorted(files):
        _, so = dyn_info(os.path.join(libdir, f))
        if so and so not in files:
            print(f'alias: {f} -> {so}')
            shutil.copy(os.path.join(libdir, f), os.path.join(libdir, so))
            files.add(so)

    # --- 1b. librerie opzionali che si bloccano all'avvio (libssh: serve solo per dischi via SSH) ---
    force = [x for x in os.environ.get('FORCE_STUB', 'libssh.so').split(',') if x]
    for target in force:
        holders = [f for f in sorted(files) if dyn_info(os.path.join(libdir, f))[1] == target]
        if not holders:
            continue
        syms = set()
        for f in holders:
            syms |= dyn_syms(os.path.join(libdir, f))[0]
        syms = sorted(x for x in syms if IDENT.match(x))
        print(f'sostituisco {target} con uno stub ({len(syms)} simboli, file: {", ".join(holders)})')
        built = build_stub(target, syms)
        if not dry:
            for f in holders:
                shutil.copy(built, os.path.join(libdir, f))

    # --- librerie di sistema Android (dall'NDK) ---
    sysdir = sysroot = None
    if ndk:
        sysroot = os.path.join(ndk, 'toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/aarch64-linux-android')
        sysdir = os.path.join(sysroot, '26')
    system = {f for f in os.listdir(sysdir)} if sysdir and os.path.isdir(sysdir) else \
        {'libc.so', 'libm.so', 'libdl.so', 'liblog.so', 'libz.so', 'libandroid.so', 'libstdc++.so'}
    system = {s for s in system if s.endswith('.so')}

    # --- 2. dipendenze raggiungibili ---
    seen, missing, queue = set(), {}, [root]
    while queue:
        cur = queue.pop()
        for n in dyn_info(cur)[0]:
            if n in system:
                continue
            if n == 'libc++_shared.so' and n not in files and sysroot and os.path.isfile(os.path.join(sysroot, n)):
                shutil.copy(os.path.join(sysroot, n), os.path.join(libdir, n))
                files.add(n)
                print('copiata libc++_shared.so dall\'NDK')
            if n in files:
                if n not in seen:
                    seen.add(n)
                    queue.append(os.path.join(libdir, n))
            else:
                missing.setdefault(n, set()).add(cur)

    if not missing:
        print('OK: tutte le dipendenze sono presenti.')
        return
    print('Librerie mancanti:', ', '.join(sorted(missing)))

    # --- simboli già disponibili ---
    provided = set()
    for p in [root] + [os.path.join(libdir, n) for n in seen]:
        provided |= dyn_syms(p)[0]
    if sysdir and os.path.isdir(sysdir):
        for s in system:
            provided |= dyn_syms(os.path.join(sysdir, s))[0]

    # --- 3. librerie "finte" per le dipendenze mancanti ---
    for name, requesters in sorted(missing.items()):
        need = set()
        for r in requesters:
            need |= dyn_syms(r)[1]
        syms = sorted(x for x in need - provided if IDENT.match(x))
        print(f'stub {name}: {len(syms)} simboli (richiesta da {", ".join(sorted(os.path.basename(r) for r in requesters))})')
        built = build_stub(name, syms)
        if not dry:
            shutil.copy(built, os.path.join(libdir, name))
    print('Fatto.')


if __name__ == '__main__':
    main()
   
