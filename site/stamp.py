#!/usr/bin/env python3
"""Puts a version on the addresses of the files in index.html. Run it after any change in public/.

Browsers and Cloudflare keep CSS, JavaScript and clips for hours or days. Without a new address, a visitor who comes back
gets the new page with the old files, and it looks broken. main.js takes the version from its own address, for the clips.
"""
import hashlib, pathlib, re

root = pathlib.Path(__file__).parent / 'public'
page = root / 'index.html'
h = hashlib.sha256()
for f in sorted(root.rglob('*')):
    if f.is_file() and f != page and f.name != '_headers':
        h.update(f.relative_to(root).as_posix().encode() + b'\0' + f.read_bytes())
v = h.hexdigest()[:10]
old = page.read_text('utf-8')
new = re.sub(r'((?:src|href)="(?!https?:|#)[\w./-]+\.(?:css|js|webp|svg))(?:\?v=\w+)?"', rf'\1?v={v}"', old)
page.write_text(new, 'utf-8')
print(v, 'changed' if new != old else 'unchanged')
