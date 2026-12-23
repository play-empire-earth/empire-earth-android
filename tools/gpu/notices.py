#!/usr/bin/env python3
"""Print the copyright and permission notices of every Mesa file that went into the built libraries.

    notices.py MESA BUILD TARGET...        run by build.sh, after ninja
"""
import re, subprocess, sys
from pathlib import Path

mesa, build, targets = Path(sys.argv[1]).resolve(), Path(sys.argv[2]).resolve(), sys.argv[3:]
ninja = lambda *a: subprocess.run(['ninja', '-C', build, '-t', *a], check=True, capture_output=True, text=True).stdout.splitlines()
names = {l.strip() for l in ninja('inputs', *targets) + ninja('deps') if l.strip() and not l.strip().endswith('(VALID)')}
files = sorted({f for f in ((build / n).resolve() for n in names) if f.is_file() and f.is_relative_to(mesa)})

notices = {}            # permission text -> its copyright lines
for f in files:
    head = f.read_bytes()[:20000].decode('utf-8', 'replace')
    for block in re.findall(r'/\*.*?\*/|(?:^[ \t]*(?://|#(?!\s*(?:include|define|if|ifndef|pragma))).*\n)+', head, re.S | re.M):
        if not re.search(r'copyright|SPDX-License-Identifier|permission is hereby', block, re.I): continue
        lines = [re.sub(r'^\s*(?:/\*+|\*+/|\*|//+|#+)?\s?|\s*\*+/\s*$', '', l).strip() for l in block.splitlines()]
        owners = [l for l in lines if re.match(r'(?:\S+\s)?\s*(?:copyright|©|\(c\))', l, re.I)]
        text = '\n'.join(l for l in lines if l not in owners).strip()
        notices.setdefault(re.sub(r'\s+', ' ', text), (text, set()))[1].update(owners)

print(f'Mesa: notices of the {len(files)} source files built into the GPU driver of this app.\n')
for _, (text, owners) in sorted(notices.items()):
    print('-' * 80, *sorted(owners), '', text, '', sep='\n')
for f in sorted((mesa / 'licenses').rglob('*')):
    if f.is_file(): print('=' * 80, f.relative_to(mesa), '', f.read_text(errors='replace'), sep='\n')
