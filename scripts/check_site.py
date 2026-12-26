"""Check offline stage dependencies and local documentation links."""
from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import urlsplit, unquote
import json
import re

root = Path(__file__).resolve().parents[1]
stage = root / 'duo'
def local(base, url):
    target = urlsplit(url)
    if target.scheme or target.netloc:
        return
    p = (base / unquote(target.path)).resolve()
    if not p.is_relative_to(root) or not p.exists():
        raise ValueError(f"Missing local reference {url} in {base}")

class References(HTMLParser):
    def handle_starttag(self, tag, attrs):
        for key, value in attrs:
            if key in ('src','href') and value:
                local(stage, value)

References().feed((stage/'index.html').read_text('utf8'))
for path in [*root.glob('*.md'), *(root/'docs').glob('*.md'), *(root/'.agents/skills').rglob('*.md')]:
    for url in re.findall(r'\]\(([^)\n]+)\)|(?:src|srcset|href)="([^"]+)"', path.read_text('utf8')):
        local(path.parent, url[0] or url[1])
for name in ['docs/one-heart.webp', 'duo/llms.txt', '.agents/skills/game-companion-scene/SKILL.md', 'duo/portraits/base.webp']:
    local(root, name)
info = json.loads((stage/'project.json').read_text('utf8'))
if not info['repository'].startswith('https://github.com/') or info['demo']['liveInference']:
    raise ValueError("Unexpected project metadata")
for f in stage.rglob('*'):
    if f.is_symlink() or f.is_file() and f.suffix not in {'.html','.css','.js','.webp','.svg','.txt','.json'}:
        raise ValueError(f'Unexpected file for static publication: {f}')
print('Stage and documentation references passed')
