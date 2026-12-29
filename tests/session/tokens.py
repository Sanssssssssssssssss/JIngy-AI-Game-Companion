"""Check complete synthetic request text with the supplied local llama.cpp vocabulary."""
import argparse
import json
from pathlib import Path
import re
import subprocess
from tempfile import TemporaryDirectory

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('windows', type=Path)
parser.add_argument('binary', type=Path, help='Path to llama-tokenize')
parser.add_argument('gguf', type=Path, help='Local GGUF with vocabulary')
args = parser.parse_args()
command = [args.binary.resolve(), '-m', args.gguf.resolve(), '--offline', '-ngl', '0',
           '--device', 'none', '--no-bos', '--no-escape', '--no-parse-special',
           '--ids', '--show-count', '--binary-file', 'message.utf8']
counts = {}
with TemporaryDirectory(dir=args.windows) as work:
    body = Path(work) / 'message.utf8'
    for index in range(3):
        for mode in ('all', 'seen'):
            path = args.windows / f'{index}-{mode}.packet.json'
            packet = json.loads(path.read_text('utf8'))
            parts = []
            for message in packet['messages']:
                content = message['content']
                body.write_bytes(content.encode('utf8'))
                run = subprocess.run(command, cwd=work, check=True, capture_output=True, timeout=300)
                found = re.search(rb'Total number of tokens:\s*(\d+)', run.stdout)
                if not found:
                    raise RuntimeError('Missing token count from llama-tokenize')
                parts.append(int(found[1]))
            print(json.dumps(dict(packet=path.name, vocabulary=args.gguf.name,
                                  textTokens=sum(parts), byMessage=parts)))
            counts[path.name] = sum(parts)

# These are the actual near-history requests. Capacity stress runs separately.
if any(counts[f'{i}-seen.packet.json'] >= counts[f'{i}-all.packet.json'] for i in range(3)):
    raise SystemExit('Check ambient history isolation and paired token counts.')
