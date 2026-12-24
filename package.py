"""Package existing builds into separate ready-to-install archives."""
from pathlib import Path
import argparse
import hashlib
import json
import sys
from zipfile import ZipFile, ZIP_DEFLATED

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT / 'tests'))
from check_package import verify


NOTICES = ('LICENSE', 'NOTICE.md', 'ASSET-LICENSE.md', 'CREDITS.md', 'THIRD-PARTY-NOTICES.md')


def archive(source, name, extra=(), *, notices_from=ROOT, output_dir=ROOT / 'releases'):
    info = json.loads((source / 'mod_info.json').read_text(encoding='utf-8-sig'))
    destination = output_dir / (name + '-' + info['version'] + '.zip')
    destination.parent.mkdir(exist_ok=True, parents=True)
    files = [source / p for p in ['mod_info.json', *info.get('jars', []), *extra]]
    if source == ROOT:
        # Ship the example sources outside data/ so the game loads only the compiled plugins.
        files.extend((source / 'src/org/moci/mechlib/example/rx78').rglob('*.java'))
    notices = [notices_from / filename for filename in NOTICES]
    for path in notices:
        if not path.is_file() or not path.read_text(encoding='utf-8-sig').strip():
            raise ValueError(f'Missing notice: {path}')
    for folder in ('data', 'graphics', 'sounds'):
        files.extend(p for p in (source / folder).rglob('*') if p.is_file() and
                     p.suffix.lower() not in {'.bak', '.log', '.psd', '.tmp', '.kra', '.aseprite'} and
                     p.name not in {'Thumbs.db', '.DS_Store'})
    with ZipFile(destination, 'w', ZIP_DEFLATED, compresslevel=6) as output:
        for path in sorted(files):
            output.write(path, name + '/' + path.relative_to(source).as_posix())
        for path in notices:
            output.write(path, name + '/' + path.name)
    with ZipFile(destination) as result:
        if result.testzip() is not None:
            raise ValueError('Invalid ZIP ' + str(destination))
    print(destination.name, len(files) + len(notices), 'files', destination.stat().st_size, 'bytes')
    return destination


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--with-moci', action='store_true')
    parser.add_argument('--output-dir', type=Path, default=ROOT / 'releases', help='Use a separate directory for preview builds')
    args = parser.parse_args()
    moci = ROOT.parent / 'Moci/MociShipPack' if args.with_moci else None
    verify(ROOT, moci)
    docs = ['README.md', 'CHANGES.md', 'docs/接入指南.md', 'docs/构建与验证.md',
            'docs/变形.md', 'docs/复合机.md', 'docs/Unit-API.md', 'docs/Atmosphere.md', 'docs/Funnels.md',
            'docs/RX78.md', 'docs/RX78-parts.png']
    packages = [archive(ROOT, 'MechLib', docs, output_dir=args.output_dir),
                archive(ROOT / 'examples/MechLibExample', 'MechLibExample', ['README.md'], output_dir=args.output_dir)]
    if moci:
        packages.append(archive(moci, 'MociShipPack', notices_from=moci.parent, output_dir=args.output_dir))
    sums = ''.join(hashlib.sha256(p.read_bytes()).hexdigest() + '  ' + p.name + '\n' for p in packages)
    (args.output_dir / 'SHA256SUMS.txt').write_text(sums, encoding='ascii')
