from pathlib import Path
import csv
import json
import re
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]


def classes(path):
    with ZipFile(path) as jar:
        return {entry for entry in jar.namelist() if entry.endswith('.class')}


def verify_rx78(root, entries, moci, load, records):
    """Validate the playable template as shipped, including the mission-only acquisition policy."""
    data = root / 'data'
    hull = 'Gundam_RX_78_2'
    prefix = 'org.moci.mechlib.example.rx78.'
    path_prefix = 'graphics/mechlib/rx78/'
    artwork = {f.relative_to(root).as_posix() for f in (root / path_prefix).rglob('*.png')}
    used = set()

    def image(path):
        if path.startswith(path_prefix):
            assert path in artwork, path  # also verify case on Windows
            used.add(path)

    def tokens(value):
        return {tag.strip() for tag in value.split(',') if tag.strip()}

    def specs(table):
        rows = [r for r in records(root, table) if r['id'].startswith(hull)]
        ids = [r['id'] for r in rows]
        assert len(ids) == len(set(ids)), table
        if moci:
            assert not set(ids).intersection(r['id'] for r in records(moci, table)), table
        for r in rows:
            assert None not in r and None not in r.values(), (table, r['id'])
            assert {'restricted', 'no_drop'} <= tokens(r['tags']), r['id']
        return {r['id']: r for r in rows}

    ships = specs('hulls/ship_data.csv')
    weapons = specs('weapons/weapon_data.csv')
    hullmods = specs('hullmods/hull_mods.csv')
    assert set(ships) == {hull, hull + '_SHIELD_L'} and len(weapons) == 14
    assert len(hullmods) == 11
    for key, row in hullmods.items():
        assert row['script'].startswith(prefix) and row['hidden'] == 'TRUE', key
        image(row['sprite'])
    for key, row in ships.items():
        assert {'HIDE_IN_CODEX', 'UNBOARDABLE'} <= tokens(row['hints']), key
        assert {'no_sell', 'no_bp_drop', 'no_dealer', 'no_derelict'} <= tokens(row['tags']), key
        assert 'moci_ms' not in tokens(row['tags']), key
    styles = load(data / 'config/hull_styles.json')
    for style in styles.values():
        for value in style.values():
            if isinstance(value, str):
                image(value)
    for value in load(data / 'config/settings.json')['graphics']['mechlib'].values():
        image(value)
    sounds = load(data / 'config/sounds.json')
    for key in ['mechlib_rx78_sabre', 'mechlib_rx78_sabre_hit']:
        for item in sounds[key]:
            assert (root / item['file']).is_file(), item
    main, shield = [load(data / 'hulls' / (key + '.ship')) for key in (hull, hull + '_SHIELD_L')]
    for ship in [main, shield]:
        assert ship['style'] in styles
        image(ship['spriteName'])
        assert set(ship['builtInMods']) <= set(hullmods) | {
            'mechlib_mobile_suit', 'fluxshunt', 'Moci_CaptainMachine', 'Moci_module_collision_controller'}
    assert 'mechlib_mobile_suit' in main['builtInMods']
    assert 'Moci_module_collision_controller' in shield['builtInMods']
    slots = {slot['id']: slot for slot in main['weaponSlots']}
    assert len(slots) == len(main['weaponSlots']) and slots['SHIELD_L']['type'] == 'STATION_MODULE'
    assert set(main['builtInWeapons']) <= slots.keys()
    for key, row in weapons.items():
        # RC8 loads .wpn files only from the root of data/weapons.
        w = load(data / 'weapons' / (key + '.wpn'))
        assert w['id'] == key and 'SYSTEM' in tokens(row['hints']), key
        assert {'no_bp_drop', 'no_sell', 'no_dealer'} <= tokens(row['tags']), key
        for field in ('everyFrameEffect', 'beamEffect'):
            if field in w:
                assert w[field].startswith(prefix) and w[field].replace('.', '/') + '.class' in entries, w[field]
        if key.endswith('_Sabre'):
            assert w['beamEffect'] and w['everyFrameEffect'] and 'mechlib_rx78_blade' in tokens(row['tags'])
            assert w['fireSoundTwo'] in sounds
        for field, path in w.items():
            if field.endswith('Sprite') and path:
                assert path.startswith(path_prefix), path
                image(path)
                for n in range(1, w.get('numFrames', 1)):
                    image(path.replace('_00.png', f'_{n:02d}.png'))
        projectile = w.get('projectileSpecId')
        if projectile and projectile != 'vulcan_shot':
            assert projectile.startswith(hull)
            proj = load(data / 'weapons/proj' / (projectile + '.proj'))
            assert proj['id'] == projectile
            image(proj.get('sprite', ''))
    assert used == artwork, sorted(artwork - used)
    variants = data / 'variants/rx78'
    module = load(variants / (hull + '_SHIELD_L_Base.variant'))
    assert module['hullId'] == shield['hullId'] == hull + '_SHIELD_L'
    mounted = set(main['builtInWeapons'].values())
    for name, left, right in [('Base', 'bazooka', 'rifle'), ('Standard', 'bazooka', 'rifle'),
                              ('DualBazooka', 'bazooka', 'bazooka'), ('DualSabre', 'Sabre', 'Sabre')]:
        key = hull + '_' + name
        v = load(variants / (key + '.variant'))
        assert v['variantId'] == key and v['hullId'] == main['hullId'] == hull
        assert not v['goalVariant'] and v['modules'] == [{'SHIELD_L': module['variantId']}]
        guns = {k: val for group in v['weaponGroups'] for k, val in group['weapons'].items()}
        assert guns['HEAD_SOURCE'] == main['builtInWeapons']['HEAD_SOURCE']
        for side, slot, mode in [('left', 'ARM_L_SOURCE', left), ('right', 'ARM_R_SOURCE', right)]:
            assert slots[slot]['type'] == 'BUILT_IN' and slots[slot]['size'] == 'MEDIUM'
            assert guns[slot] == hull + '_arm_' + side + '_gun_' + mode
            assert hull + '_WeaponSwap_' + side + '_' + mode in set(v['hullMods']) & hullmods.keys()
        mounted.update(guns.values())
    assert mounted == weapons.keys()
    mission = data / 'missions/MechLib_RX78'
    assert 'MechLib_RX78' in (mission.parent / 'mission_list.csv').read_text('utf-8-sig').splitlines()
    assert (mission / load(mission / 'descriptor.json')['icon']).is_file()
    assert (mission / 'mission_text.txt').stat().st_size
    script = (mission / 'MissionDefinition.java').read_text(encoding='utf-8')
    assert 'package data.missions.MechLib_RX78;' in script
    assert re.findall(r'addToFleet\(FleetSide.PLAYER, "([^"]+)"', script) == [
        hull + '_' + name for name in ['Standard', 'DualBazooka', 'DualSabre']]
    sources = root / 'src/org/moci/mechlib/example/rx78'
    assert (sources / 'Rx78Tuning.java').is_file()
    for path in sources.rglob('*.java'):
        assert path.relative_to(root / 'src').with_suffix('.class').as_posix() in entries, path
    for path in (data / 'campaign').rglob('*'):
        if path.is_file():
            assert hull.encode() not in path.read_bytes(), path
    print('RX-78-2: three mission loadouts,', len(weapons), 'weapons,', len(artwork), 'images verified')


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
    verify_rx78(root, entries, moci, load, records)
    print('Verified MechLib', info['version'], len(entries), 'classes and', len(registered), 'registered scripts')


if __name__ == '__main__':
    verify()
