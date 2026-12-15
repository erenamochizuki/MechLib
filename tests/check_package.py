from pathlib import Path
import csv
import json
import re
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]


def classes(path):
    with ZipFile(path) as jar:
        return {entry for entry in jar.namelist() if entry.endswith('.class')}


def verify(root=ROOT, moci=None):
    def load(path):
        content = path.read_text(encoding='utf-8-sig')
        if path.suffix == '.system':  # Starsector accepts trailing commas in engine records.
            content = re.sub(r',\s*([}\]])', r'\1', content)
        return json.loads(content)

    def records(mod, table):
        with (mod / 'data' / table).open(encoding='utf-8-sig', newline='') as stream:
            return [r for r in csv.DictReader(stream) if r.get('id') and not r['id'].startswith('#')]

    info = load(root / 'mod_info.json')
    assert info['id'] == 'moci_mechlib'
    assert {item['id'] for item in info['dependencies']} == {'lw_lazylib', 'MagicLib'}
    entries = classes(root / info['jars'][0])
    settings = load(root / 'data/config/settings.json')
    registered = [info['modPlugin'], *settings['plugins'].values()]
    for sprites in settings['graphics'].values():
        for path in sprites.values():
            assert (root / path).is_file(), path
    for table in ['hullmods/hull_mods.csv', 'shipsystems/ship_systems.csv']:
        rows = records(root, table)
        ids = {r['id'] for r in rows}
        assert len(ids) == len(rows), table
        if 'hullmods' in table:
            assert 'Moci_air_squadron_manager' in ids and 'mechlib_mobile_suit' in ids
            assert sum('moci_tactical' in row['tags'] for row in rows) == 5
            for r in rows:
                registered.append(r['script'])
                if r['sprite'].startswith('graphics/hullmods/mechlib/'):
                    assert (root / r['sprite']).is_file(), r['sprite']
        else:
            for item in ids:
                registered.append(load(root / 'data/shipsystems' / (item + '.system'))['statsScript'])
        if moci:
            collisions = ids & {r['id'] for r in records(moci, table)}
            assert not collisions, collisions
    for name in registered:
        assert name.replace('.', '/') + '.class' in entries, name
    assert not any('GNShieldAI' in name or name.startswith('org/moci/filmshield/') for name in entries)
    if moci:
        main = classes(moci / 'jars/MociShipPack.jar')
        assert not entries & main, entries & main
        assert not any('GNShieldAI' in name for name in main)
        assert any(d['id'] == info['id'] for d in load(moci / 'mod_info.json')['dependencies'])
    for mod in [root, root / 'examples/MechLibExample'] + ([moci] if moci else []):
        with (mod / 'data/config/mechlib/providers.csv').open(encoding='utf-8-sig') as f:
            providers = list(csv.DictReader(f))
        assert len(providers) == 1 and providers[0]['modId'] == load(mod / 'mod_info.json')['id']
        config = load(mod / providers[0]['config'])
        for path in config.get('textFiles', []):
            assert isinstance(load(mod / path), dict), path
        if mod == root:
            assert not config.get('wingIds') and not config.get('wingTags')
        if config.get('squadDirectory'):
            assert len(list((mod / config['squadDirectory']).glob('Moci_CombatSquad_*.csv'))) == 7
    print('Verified MechLib', info['version'], len(entries), 'classes and', len(registered), 'registered scripts')


if __name__ == '__main__':
    verify()
