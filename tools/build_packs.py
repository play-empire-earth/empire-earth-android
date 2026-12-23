#!/usr/bin/env python3
"""Build the Android app's download packs from a staged phone stack.

    build_packs.py STACK OUT

STACK has the layout docs/HOW-IT-WORKS.md describes (Ubuntu display root, Box64 with its glibc, Wine,
a Wine prefix and an installed Empire Earth). OUT receives `manifest.json` and content-addressed
`parts/<sha256>` files of at most 24 MiB (the Cloudflare Pages per-file limit is 25 MiB).

Three packs, each one zstd-compressed tar split into parts:
  runtime  -> the app's rootfs: Ubuntu arm64 userland + /opt/ee (Box64) + /opt/wine
  prefix   -> the Wine prefix (C: drive, registry with the phone settings)
  game     -> "Empire Earth/", extracted into the prefix's C: drive
Needs `zstd` and `aarch64-linux-gnu-gcc` (for the Box64 launcher, run-box64.c). Deterministic for the same input."""
import hashlib, io, json, os, subprocess, sys, tarfile, tempfile, threading
from pathlib import Path

from campaign_defaults import defaults

PART = 24 << 20

# The game exits silently when Windows reports no audio output device; a null ALSA sink is enough.
ASOUND = b'pcm.!default { type null }\nctl.!default { type null }\n'


def launcher():
    """The static Box64 launcher, as on the proven Termux stack."""
    out = Path(tempfile.mkdtemp()) / 'run-box64'
    subprocess.run(['aarch64-linux-gnu-gcc', '-static', '-O2', '-s', '-o', str(out), str(Path(__file__).with_name('run-box64.c'))],
                   check=True)
    return out.read_bytes()


def entries(src, dst, skip=lambda rel: False):
    """(source path, archive name) for a tree, sorted, directories before their contents."""
    src = Path(src)
    yield src, dst
    for root, dirs, files in os.walk(src):
        dirs.sort(); rel_root = Path(root).relative_to(src)
        for name in sorted(dirs + files):
            rel = (rel_root / name).as_posix()
            if skip(rel): continue
            if name in dirs and not (Path(root) / name).is_symlink():
                yield Path(root) / name, f'{dst}/{rel}'
            elif name in files or (Path(root) / name).is_symlink():
                yield Path(root) / name, f'{dst}/{rel}'
        dirs[:] = [d for d in dirs if not skip((rel_root / d).as_posix()) and not (Path(root) / d).is_symlink()]


def add(tar, path, name):
    info = tar.gettarinfo(str(path), name)
    info.uid = info.gid = 0; info.uname = info.gname = ''
    if info.issym() and '/wine-full/' in info.linkname:       # the staged prefix links its 32-bit DLLs into Wine
        info.linkname = '/opt/wine/' + info.linkname.split('/wine-full/', 1)[1]
    if info.isfile():
        with open(path, 'rb') as f: tar.addfile(info, f)
    elif info.isdir() or info.issym() or info.islnk(): tar.addfile(info)


def add_bytes(tar, name, data, mode=0o644):
    info = tarfile.TarInfo(name); info.size = len(data); info.mode = mode; info.mtime = 0
    tar.addfile(info, io.BytesIO(data))


def pack(out, pid, fill):
    """Tar -> zstd -> parts. Returns the manifest entry."""
    z = subprocess.Popen(['zstd', '-19', '-T0', '-q', '-c'], stdin=subprocess.PIPE, stdout=subprocess.PIPE)
    parts, whole, size = [], hashlib.sha256(), [0]

    def drain():
        while True:
            data = z.stdout.read(PART)
            while data and len(data) < PART:
                more = z.stdout.read(PART - len(data))
                if not more: break
                data += more
            if not data: return
            h = hashlib.sha256(data).hexdigest(); whole.update(data)
            (out / 'parts' / h).write_bytes(data)
            parts.append({'path': f'parts/{h}', 'bytes': len(data), 'sha256': h})
            if len(data) < PART: return
    reader = threading.Thread(target=drain); reader.start()
    counted = Counting(z.stdin)
    with tarfile.open(fileobj=counted, mode='w|', format=tarfile.PAX_FORMAT) as tar: fill(tar)
    z.stdin.close(); reader.join(); assert z.wait() == 0
    entry = {'id': pid, 'tarBytes': counted.n, 'bytes': sum(p['bytes'] for p in parts), 'sha256': whole.hexdigest(),
             'parts': parts}
    print(pid, f"{counted.n >> 20} MiB tar -> {entry['bytes'] >> 20} MiB in {len(parts)} parts", flush=True)
    return entry


class Counting:
    def __init__(self, f): self.f = f; self.n = 0
    def write(self, b): self.n += len(b); return self.f.write(b)


def main():
    stack, out = Path(sys.argv[1]).resolve(), Path(sys.argv[2])
    (out / 'parts').mkdir(parents=True, exist_ok=True)
    root = stack / 'software-display/display-root'
    wine = stack / 'wine-full'
    game = stack / 'game-test/Empire Earth'

    def runtime(tar):
        for p, n in entries(root, 'rootfs', skip=lambda rel: rel == 'etc/asound.conf'): add(tar, p, n)
        add_bytes(tar, 'rootfs/etc/asound.conf', ASOUND)
        for d in ('rootfs/opt', 'rootfs/opt/ee')[(root / 'opt').exists():]:
            info = tarfile.TarInfo(d); info.type = tarfile.DIRTYPE; info.mode = 0o755; tar.addfile(info)
        for p, n in entries(stack / 'glibc/lib', 'rootfs/opt/ee/lib'): add(tar, p, n)
        for p, n in entries(stack / 'glibc/x86_64', 'rootfs/opt/ee/x86_64'): add(tar, p, n)
        add(tar, stack / 'glibc/box64', 'rootfs/opt/ee/box64')
        for notice in ('NOTICE-GPL-3', 'NOTICE-LGPL-2.1'): add(tar, stack / 'glibc' / notice, f'rootfs/opt/ee/{notice}')
        add_bytes(tar, 'rootfs/opt/ee/run-box64', launcher(), 0o755)
        # Headers and static import libraries are only for building against Wine.
        ours = Path(__file__).resolve().parent.parent / 'app/src/main/assets/rootfs/opt/wine'      # see tools/wine
        for p, n in entries(wine, 'rootfs/opt/wine', skip=lambda rel: rel == 'include' or rel.endswith('.a') or (ours / rel).is_file()): add(tar, p, n)
        for p in sorted(ours.rglob('*')):
            if p.is_file(): add_bytes(tar, f'rootfs/opt/wine/{p.relative_to(ours).as_posix()}', p.read_bytes(), 0o755)

    def prefix(tar):
        for p, n in entries(stack / 'glibc/wine-prefix-console', 'prefix', skip=lambda rel: rel == 'drive_c/Empire Earth'):
            add(tar, p, n)

    def game_files(tar):
        # Not part of the game: a log, autosaves and an unused DirectDraw wrapper. (redist/ holds the Miles sound
        # providers; without it the game crashes in its mixer a couple of minutes in.)
        unused = ('0_Error.log', 'ddraw.dll', 'ddraw_.dll')
        seeds = list(defaults())
        seed_names = {name for _, _, name, _ in seeds}
        for p, n in entries(game, 'Empire Earth', skip=lambda rel: rel in unused or rel.startswith('Data/Saved Games/') or (rel.startswith('Users/default/') and Path(rel).name in seed_names)):
            add(tar, p, n)
        for campaign, expected_sha, name, data in seeds:
            assert hashlib.sha256((game / 'Data/Campaigns' / f'{campaign}.ssa').read_bytes()).hexdigest() == expected_sha
            add_bytes(tar, f'Empire Earth/Users/default/{name}', data)

    manifest = {'schema': 1, 'packs': [pack(out, 'runtime', runtime), pack(out, 'prefix', prefix), pack(out, 'game', game_files)]}
    (out / 'manifest.json').write_text(json.dumps(manifest, indent=1) + '\n')
    print(json.dumps({'parts': sum(len(p['parts']) for p in manifest['packs']),
                      'MiB': sum(p['bytes'] for p in manifest['packs']) >> 20}))


if __name__ == '__main__':
    main()
