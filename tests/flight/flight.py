"""Offline by default. From MechLib run `python -B tests/flight/flight.py --run` after Full ends.

Windows, Python 3.11+, JDK 17, Starsector 0.98a-RC8. Reads the sibling Lab's
configuration and source only. No Lab server, current pointer, saved games or PID files.
Live mode stages private copies of the core resources and may take some time.
The test closes its own child and keeps the receipt and logs in flight/reports/<run>.
"""
import argparse
import importlib.util
import json
import os
from pathlib import Path
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import time
from types import SimpleNamespace
import uuid
import zipfile
import zlib

HERE = Path(__file__).resolve().parent
MECH = HERE.parents[1]
LAB_SOURCE = MECH.parent / 'MociTestLab'
MISSION = 'MechLib_Flight'
MODS = {'lw_lazylib', 'MagicLib', 'moci_mechlib', 'mechlib_example', 'moci_test_bridge'}
REQUIRED = {'example-deployed', 'identity', 'squad-provider', 'example-profile', 'two-live-wingmen',
            'fighter-collision', 'collision-override', 'collision-restored', 'turret-enabled',
            'turret-reserved', 'turret-owner', 'turret-docked', 'turret-released',
            'above-return-threshold', 'below-return-threshold', 'refit-request', 'single-berth',
            'refit-exclusive', 'duplicate-denied', 'approach', 'berth-occupied', 'landed',
            'repaired-before-launch', 'ordered-cycle', 'cooldown-started', 'native-launch',
            'berth-reusable', 'recovered', 'same-wingmen-after-launch'}


def require(condition, reason):
    if not condition:
        raise RuntimeError(reason)


def write_json(path, obj):
    tmp = path.with_name(path.name + '.tmp')
    tmp.write_text(json.dumps(obj, ensure_ascii=False, indent=2), encoding='utf8')
    tmp.replace(path)


def icon():
    # Original 64px crosshair for the mission list. No dependency on another mod's assets.
    def chunk(tag, body):
        return struct.pack('>I', len(body)) + tag + body + struct.pack('>I', zlib.crc32(tag + body))
    raw = bytearray()
    for y in range(-32, 32):
        raw.append(0)
        for x in range(-32, 32):
            raw.extend((112, 233, 215) if 410 <= x*x + y*y <= 512 or not x or not y else (10, 31, 51))
    return (b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', 64, 64, 8, 2, 0, 0, 0))
            + chunk(b'IDAT', zlib.compress(raw)) + chunk(b'IEND', b''))


def private_lab(root):
    # Import only a copy. Its __file__, ROOT, BRIDGE and LAB point into this newly made tree.
    script = root / 'scripts/lab.py'
    script.parent.mkdir()
    shutil.copyfile(LAB_SOURCE / 'scripts/lab.py', script)
    spec = importlib.util.spec_from_file_location('flight_private_lab', script)
    lab = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(lab)
    require(lab.ROOT == root and lab.LAB == root / '.lab' and lab.BRIDGE == root / 'bridge', 'Bad private paths')
    for name in ('mechlib/mod', 'mechlib/src'):
        shutil.copytree(LAB_SOURCE / 'bridge' / name, lab.BRIDGE / name)
    for name in ('data/scripts/testlab/Moci_CampaignProbe.java', 'data/scripts/testlab/Moci_LayoutProbe.java',
                 'com/fs/starfarer/api/impl/campaign/rulecmd/Moci_LabStart.java'):
        dst = lab.BRIDGE / 'src' / name
        dst.parent.mkdir(exist_ok=True, parents=True)
        shutil.copyfile(LAB_SOURCE / 'bridge/src' / name, dst)
    for name in ('MissionDefinition.java', 'FlightCheck.java'):
        shutil.copyfile(HERE / name, lab.BRIDGE / 'mechlib/src' / name)
    return lab


def mission_files(bridge, game):
    data = bridge / 'data'
    settings = data / 'config/settings.json'
    config = json.loads(settings.read_text(encoding='utf-8-sig'))
    config['plugins']['mechlib_flight_gate'] = f'data.missions.{MISSION}.MissionDefinition$Title'
    write_json(settings, config)
    mission = data / 'missions' / MISSION
    mission.mkdir(parents=True)
    (mission.parent / 'mission_list.csv').write_text('mission\n' + MISSION + '\n', encoding='ascii')
    (mission / 'mission_text.txt').write_text('Standalone MechLib example flight.', encoding='ascii')
    (mission / 'icon.png').write_bytes(icon())
    write_json(mission / 'descriptor.json', {'title': 'MechLib Flight', 'difficulty': 'Test', 'icon': 'icon.png',
                                             'background': 'graphics/backgrounds/background5.jpg'})
    # The private carrier doubles as the only possible turret host. Keep just one available large mount.
    variants = game / 'starsector-core/data/variants'
    host = json.loads((variants / 'astral_Elite.variant').read_text(encoding='utf-8-sig'))
    require(host['hullId'] == 'astral' and (variants / 'atlas_Standard.variant').is_file(), 'Unexpected stock variants')
    weapons = {key for group in host['weaponGroups'] for key in group['weapons']}
    require({'WS 011', 'WS 012'} <= weapons, 'Expected two occupied Astral turret slots')
    for group in host['weaponGroups']:
        group['weapons'].pop('WS 011', None)
    host.update(variantId='mechlib_flight_astral', displayName='Flight', wings=[], goalVariant=False)
    (data / 'variants').mkdir()
    write_json(data / 'variants/mechlib_flight_astral.variant', host)


def stage(root, run, cfg, game, jdk):
    lab = private_lab(root)
    mods = lab.run_mods(game, None, MECH, example=True)
    require(set(mods) == MODS, f'Unexpected mods {list(mods)}')
    for folder in ('saves/common', 'mods', 'starsector-core', 'screenshots'):
        (run / folder).mkdir(parents=True)
    (run / 'saves/common/moci_lab_owner.txt.data').write_text(run.name, encoding='ascii')
    for key, source in mods.items():
        require(lab.mod_id(source / 'mod_info.json') == key, f'Unexpected mod id in {source}')
        lab.stage_mod(source, run / 'mods' / key)
    write_json(run / 'mods/enabled_mods.json', {'enabledMods': list(mods)})
    bridge = run / 'mods/moci_test_bridge'
    mission_files(bridge, game)
    jar = bridge / 'jars' / lab.JAR
    jar.parent.mkdir()
    mech = run / 'mods/moci_mechlib'
    example = run / 'mods/mechlib_example'
    require((example / 'data/variants/mechlib_example_leader_Test.variant').is_file(), 'Missing example variant')
    lab.build(game, jdk, None, mech / lab.MECH_JAR, destination=jar)
    with zipfile.ZipFile(jar) as z:
        names = set(z.namelist())
        for cls in ('MissionDefinition', 'MissionDefinition$Title', 'FlightCheck'):
            require(f'data/missions/{MISSION}/{cls}.class' in names, f'Missing {cls}')
        require('data/scripts/testlab/MechLibBridge.class' in names and
                'data/scripts/testlab/Moci_TestBridge.class' not in names, 'Wrong bridge profile')
    manifest = dict(run=run.name, mods=list(mods), heapMiB=lab.validate_heap(cfg.get('heapMiB', 4096)),
                    mission=MISSION, **lab.mech_inputs(mech), exampleSha256=lab.fingerprint(example),
                    bridgeSha256=lab.sha256(jar), labScriptSha256=lab.sha256(Path(lab.__file__)))
    write_json(run / 'manifest.json', manifest)
    return lab, manifest


def latest(common, prefix, valid):
    frames = []
    for i in (0, 1):
        try:
            item = json.loads((common / f'{prefix}{i}.json.data').read_text(encoding='utf-8-sig'))
            if valid(item):
                frames.append(item)
        except (FileNotFoundError, PermissionError, UnicodeError, json.JSONDecodeError):
            pass  # Double-buffered game files can briefly be incomplete.
    return max(frames, key=lambda frame: frame['sequence'], default=None)


def validate(frame, run_id):
    require(frame.get('run') == run_id and frame.get('mission') == MISSION, 'Foreign flight receipt')
    require(frame.get('result') == 'passed' and frame.get('failures') == [], f"Battle failed: {frame.get('failures')}")
    missing = REQUIRED - set(frame['checks'])
    require(not missing, f'Missing checks: {sorted(missing)}')
    order = iter(e['event'] for e in frame['events'])
    for label in ('deployed', 'docked', 'turret-released', 'refit-request', 'APPROACHING', 'REPAIRING',
                  'TAKING_OFF', 'COMPLETED', 'release-checked'):
        require(label in order, f'Missing or out-of-order event: {label}')
    by_event = {event['event']: event for event in frame['events']}
    require(by_event['docked']['docked'] and not by_event['turret-released']['turret'], 'Missing turret release')
    for label in ('REPAIRING', 'TAKING_OFF'):
        item = by_event[label]
        require(item['reserved'] == 1 and item['berth'] == frame['berth'], f'Lost berth during {label}')
    require(frame['variant'] == 'mechlib_example_leader_Test' and frame['collision'] == 'FIGHTER'
            and [(w['slot'], w['variant']) for w in frame['wingmen']] == [(0, 'lasher_Standard'), (1, 'lasher_PD')],
            'Wrong final formation')
    require(frame['state'] == 'COMPLETED' and frame['reserved'] == 0 and frame.get('berth')
            and frame['launchReason'] == 'native_launch_complete' and frame['hull'] > .95
            and not frame['landing'] and not frame['liftingOff'], 'Incomplete recovery')


def watch(run, child, report):
    common = run / 'saves/common'
    sent = False
    deadline = time.monotonic() + 150
    last = 0
    while time.monotonic() < deadline:
        require(child.poll() is None, f'Flight JVM exited with {child.returncode}')
        error = common / 'mechlib_flight_error.txt.data'
        if error.exists():
            raise RuntimeError(error.read_text(encoding='utf8'))
        if not sent:
            title = latest(common, 'moci_lab_', lambda x: x.get('phase') == 'TITLE' and x.get('mechlibReady')
                           and 0 <= time.time() * 1000 - x['timeMs'] < 4000)
            if title:
                require(title['mociEnabled'] is False and MODS <= set(title['versions']), 'Wrong title registry')
                report['title'] = title
                write_json(common / 'mechlib_flight_start.json.data',
                           {'run': run.name, 'deadline': int(time.time() * 1000) + 12000})
                sent = True
                print('Standalone title ready. Requested flight mission.', flush=True)
                deadline = time.monotonic() + 300
        else:
            frame = latest(common, 'mechlib_flight_', lambda x: x.get('run') == run.name and x.get('mission') == MISSION)
            if frame and frame['sequence'] > last:
                last = frame['sequence']
                report['battle'] = frame
                print(f"{frame['seconds']:6.1f}s {frame['phase']} {frame.get('state')} wings={len(frame.get('wingmen', []))} "
                      f"docked={frame.get('docked')} reserved={frame.get('reserved')} hp={frame.get('hull')}", flush=True)
                if frame['result'] != 'running':
                    validate(frame, run.name)
                    return
        time.sleep(.2)
    raise TimeoutError('No final mission receipt' if sent else 'Standalone title timeout')


def live(lab, game, run, manifest):
    reports = HERE / 'reports'
    require(reports.resolve() == reports, 'Redirected reports directory')
    out = reports / run.name
    out.mkdir(parents=True)
    print('Flight report:', out / 'report.json', flush=True)
    report = {'manifest': manifest, 'result': 'failed'}
    write_json(out / 'report.json', {**report, 'result': 'running'})
    child = None

    def start(args, **options):
        # Only the copied launcher sees this function. Hold the actual child handle through exit.
        nonlocal child
        require(child is None and options['cwd'] == run / 'starsector-core'
                and Path(args[0]) == game / 'jre/bin/javaw.exe' and f'-Dmoci.testlab.run={run.name}' in args
                and args[-1] == 'com.fs.starfarer.StarfarerLauncher', 'Unexpected launcher invocation')
        child = subprocess.Popen([args[0], '-XX:-UsePerfData', f'-Djava.io.tmpdir={run.parent}',
                                  f'-Duser.home={run.parent}', *args[1:]], **options)
        report['childPid'] = child.pid
        return child

    try:
        print('Copying private core resources...', flush=True)
        for folder in ('data', 'graphics', 'sounds'):
            shutil.copytree(game / 'starsector-core' / folder, run / 'starsector-core' / folder)
        lab.subprocess = SimpleNamespace(Popen=start, DEVNULL=subprocess.DEVNULL, STDOUT=subprocess.STDOUT)
        lab.launch(game, run)
        require(child is not None, 'No flight child handle')
        watch(run, child, report)
        report['result'] = 'passed'
    except (Exception, KeyboardInterrupt) as exc:
        report['failure'] = str(exc) or type(exc).__name__
    finally:
        if child is not None:
            if child.poll() is None:
                child.terminate()
            child.wait(timeout=15)
        for filename in ('launcher.log', 'starsector-core/starsector.log'):
            if (run / filename).is_file():
                shutil.copyfile(run / filename, out / Path(filename).name)
        lines = []
        for log in out.glob('*.log'):
            with log.open(encoding='utf8', errors='replace') as stream:
                for line in stream:
                    if re.search(r'\b(?:ERROR|FATAL)\b|Exception in thread|Caused by:', line):
                        lines.append(line.strip()[:500])
        report['logMatches'] = len(lines)
        report['logSamples'] = lines[:40]
        if lines and report['result'] == 'passed':
            report['result'] = 'review_logs'
        write_json(out / 'report.json', report)
    print(report['result'], report.get('failure', ''), 'log matches:', len(lines))
    return {'passed': 0, 'review_logs': 2, 'failed': 1}[report['result']]


def main():
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--check', action='store_true', help='stage and compile only (default)')
    mode.add_argument('--run', action='store_true', help='launch one private RC8 game after Full has ended')
    args = parser.parse_args()
    cfg = json.loads((LAB_SOURCE / 'lab.local.json').read_text(encoding='utf-8-sig'))
    game, jdk = [(LAB_SOURCE / cfg[key]).resolve(strict=True) for key in ('gameRoot', 'jdkHome')]
    require(not HERE.is_relative_to(game) and not HERE.is_relative_to(LAB_SOURCE.resolve()), 'Unexpected flight path')
    require((MECH / 'jars/MechLib.jar').is_file(), 'Build MechLib.jar first')
    sys.dont_write_bytecode = True
    with tempfile.TemporaryDirectory(prefix='work-', dir=HERE) as name:
        root = Path(name)
        require(root.resolve() == root and root.parent == HERE, 'Redirected work directory')
        os.environ.update(TEMP=name, TMP=name, TMPDIR=name)
        run = root / uuid.uuid4().hex
        lab, manifest = stage(root, run, cfg, game, jdk)
        print('Standalone staging and compilation passed, MechLib SHA-256', manifest['mechlibSha256'])
        if args.run:
            return live(lab, game, run, manifest)
        print('Offline check only. No game launched.')
        return 0


if __name__ == '__main__':
    sys.exit(main())
