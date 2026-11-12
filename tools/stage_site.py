#!/usr/bin/env python3
"""Assemble the ee-android.pages.dev upload: the download page, the packs and the APK.

    stage_site.py PACKS APK OUT        then: wrangler pages deploy OUT --project-name ee-android --branch main

PACKS is build_packs.py's output (manifest.json + parts/). Checks every part against the manifest first."""
import hashlib, json, shutil, sys
from pathlib import Path

packs, apk, out = (Path(a) for a in sys.argv[1:4])
manifest = json.loads((packs / 'manifest.json').read_text())
for pack in manifest['packs']:
    for part in pack['parts']:
        data = (packs / part['path']).read_bytes()
        assert len(data) == part['bytes'] and hashlib.sha256(data).hexdigest() == part['sha256'], part['path']
        assert len(data) <= 25 << 20, 'Cloudflare Pages serves files up to 25 MiB'
shutil.rmtree(out, ignore_errors=True)
shutil.copytree(Path(__file__).resolve().parents[1] / 'site', out)
shutil.copytree(packs, out / 'v1', ignore=shutil.ignore_patterns('*.log'))
staged_apk = out / 'EmpireEarth.apk'
shutil.copy(apk, staged_apk)
digest = hashlib.sha256(staged_apk.read_bytes()).hexdigest()
(out / 'EmpireEarth.apk.sha256').write_text(f'{digest}  {staged_apk.name}\n', encoding='ascii')
print(json.dumps({'out': str(out), 'files': sum(1 for p in out.rglob('*') if p.is_file()),
                  'MiB': sum(p.stat().st_size for p in out.rglob('*') if p.is_file()) >> 20}))
