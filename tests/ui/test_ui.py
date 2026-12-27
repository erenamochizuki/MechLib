#!/usr/bin/env python3
"""Headless management UI tests. Compile tests only, using existing distribution JARs."""
import argparse
import csv
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
ENGINE = ('starfarer.api.jar', 'starfarer_obf.jar', 'fs.common_obf.jar', 'fs.sound_obf.jar',
          'lwjgl.jar', 'lwjgl_util.jar', 'log4j-1.2.9.jar', 'json.jar')


def rows(path):
    with path.open(encoding='utf-8-sig', newline='') as stream:
        return [{k: v for k, v in row.items() if k and v is not None} for row in csv.DictReader(stream)]


def assets(scenario, moci):
    providers, text, tables = [], {}, {}
    for root in ([ROOT, moci] if scenario == 'moci' else [ROOT]):
        for provider in rows(root / 'data/config/mechlib/providers.csv'):
            if not provider.get('modId') or provider['modId'].startswith('#'):
                continue
            providers.append(provider)
            config = provider['config']
            text[config] = (root / config).read_text(encoding='utf-8-sig')
            data = json.loads(text[config])
            for path in data.get('textFiles', []):
                text[path] = (root / path).read_text(encoding='utf-8-sig')
            if data.get('squadDirectory'):
                for table in (root / data['squadDirectory']).glob('*.csv'):
                    tables[table.relative_to(root).as_posix()] = rows(table)
    if scenario in ('directory', 'missing-csv'):
        providers.append({'modId': 'example', 'config': 'example.json'})
        text['example.json'] = '{"squadDirectory":"example/"}'
        for name in ('Configs', 'Manufacturers', 'Callsigns', 'AI_Callsigns', 'AI_PilotNames', 'AI_Portraits', 'SquadNames'):
            if scenario == 'missing-csv' and name == 'AI_Portraits':
                continue
            tables['example/Moci_CombatSquad_' + name + '.csv'] = []
    if scenario == 'moci':
        layout = 'data/config/Moci_UILayout/combat_squad_dialog.json'
        text[layout] = (moci / layout).read_text(encoding='utf-8-sig')
        types = 'data/config/Moci_ShipboardAI/Moci_ShipboardAI_Types.csv'
        tables[types] = rows(moci / types)
    return json.dumps(dict(providers=providers, text=text, csv=tables), ensure_ascii=False)


def cp(paths):
    return os.pathsep.join(map(str, paths))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    local = ROOT / 'lib'
    parser.add_argument('--lib', type=Path, default=local if (local / ENGINE[0]).is_file() else ROOT.parent / 'Moci/lib')
    parser.add_argument('--jar', type=Path, default=ROOT / 'jars/MechLib.jar')
    parser.add_argument('--jdk', type=Path, help='JDK 17 home (default: JAVA_HOME or PATH)')
    parser.add_argument('--moci', nargs='?', type=Path, const=ROOT.parent / 'Moci/MociShipPack', help='include MociShipPack directory')
    parser.add_argument('--script-loader', action='store_true', help='use the selected game script class loader in an isolated JVM')
    parser.add_argument('--missing-csv', action='store_true', help='also test an incomplete third-party squad directory')
    args = parser.parse_args()
    home = args.jdk or os.environ.get('JAVA_HOME')
    tools = [shutil.which(str(Path(home) / 'bin' / name) if home else name) for name in ('java', 'javac')]
    if not all(tools):
        parser.error('JDK not found. Use --jdk PATH.')
    java, javac = tools
    engine = [args.lib.resolve() / name for name in ENGINE]
    mods = [args.jar.resolve()]
    scenarios = ['standalone', 'directory']
    if args.moci:
        mods.append(args.moci.resolve() / 'jars/MociShipPack.jar')
        scenarios.append('moci')
    if args.missing_csv:
        scenarios.append('missing-csv')
    for path in engine + mods:
        if not path.is_file():
            parser.error(f'Missing dependency: {path}')
    hashes = {path: hashlib.sha256(path.read_bytes()).hexdigest() for path in mods}
    for path, digest in hashes.items():
        print(f'{path.name} SHA-256 {digest}', flush=True)
    if args.moci:
        with zipfile.ZipFile(mods[1]) as jar:
            if 'data/campaign/intel/Moci_CombatSquadManagerIntel.class' in jar.namelist():
                parser.error('Duplicate management Intel in MociShipPack.jar')
    failures = []
    with tempfile.TemporaryDirectory(prefix='mechlib-ui-') as temp:
        base = Path(temp)
        host, tests = base / 'host', base / 'tests'
        compile_cmd = [javac, '--release', '17', '-encoding', 'UTF-8', '-proc:none', '-sourcepath', str(base)]
        subprocess.run([*compile_cmd, '-cp', cp(engine), '-d', host, HERE / 'UiFixture.java', HERE / 'ScriptCheck.java'], check=True)
        subprocess.run([*compile_cmd, '-cp', cp([host, *engine, mods[0]]), '-d', tests, HERE / 'ManagementUiTest.java'], check=True)
        if args.moci:
            subprocess.run([*compile_cmd, '-cp', cp([host, tests, *engine, *mods]), '-d', tests, HERE / 'MociUiTest.java'], check=True)
        run = [java, '-Djava.awt.headless=true', '-Dfile.encoding=UTF-8']
        subprocess.run([*run, '-cp', cp([*engine, mods[0]]), 'data.campaign.fighter.ui.Moci_AirSquadronLayout'], check=True)
        mode = 'script' if args.script_loader else 'jvm'
        if args.script_loader:
            # The same JVM option used by the 0.98a launcher for its obfuscated engine classes.
            run.append('-noverify')
        for case in scenarios:
            data = base / (case + '.json')
            data.write_text(assets(case, args.moci), encoding='utf-8')
            jars = mods if case == 'moci' else mods[:1]
            print(f'Running {case} ({mode})', flush=True)
            result = subprocess.run([*run, '-cp', cp([host, *engine]), 'ScriptCheck', mode, case, data, tests, *jars], cwd=base)
            if result.returncode:
                failures.append(case)
    if any(hashlib.sha256(p.read_bytes()).hexdigest() != digest for p, digest in hashes.items()):
        raise SystemExit('A JAR changed during the test. Rerun on a stable build.')
    if failures:
        raise SystemExit('Failed UI scenarios: ' + ', '.join(failures))


if __name__ == '__main__':
    main()
