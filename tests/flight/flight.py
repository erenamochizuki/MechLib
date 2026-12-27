"""Offline by default. From MechLib run `python -B tests/flight/flight.py --run` after Full ends.
Add --campaign for the two-engagement composite test and save/reload in a disposable campaign.
Add --d-hulls instead to fly a damaged skin leader and a damaged frame in the mission.

Windows, Python 3.11+, JDK 17, Starsector 0.98a-RC8 or 0.98.5a-RC10. Reads the selected Lab's
configuration and source only. No Lab server, current pointer, saved games or PID files.
Live mode stages private copies of the core resources and may take some time.
The test runs on Lab's private desktop, verifies the JVM and keeps its handle through
shutdown. The receipt and logs stay in flight/reports/<run>.
"""
import argparse
import csv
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
from unittest.mock import patch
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
            'destroyer-source', 'destroyer-fighter-collision', 'destroyer-wingman-eligible',
            'provider-sizes-isolated', 'destroyer-not-turret',
            'turret-reserved', 'turret-owner', 'turret-docked', 'turret-released',
            'above-return-threshold', 'below-return-threshold', 'refit-request', 'single-berth',
            'refit-exclusive', 'duplicate-denied', 'approach', 'berth-occupied', 'landed',
            'repaired-before-launch', 'ordered-cycle', 'cooldown-started', 'native-launch',
            'berth-reusable', 'recovered', 'same-wingmen-after-launch',
            'derived-identity', 'derived-effect', 'turret-mode-lock', 'turret-mode-unlocked', 'refit-mode-lock',
            'atmosphere-adapted', 'atmosphere-penalty', 'atmosphere-granted', 'atmosphere-revoked',
            'atmosphere-cleared', 'funnel-hints', 'funnel-range', 'funnel-damage', 'funnel-removed',
            'funnel-drone', 'funnel-unbound',
            'frame-config', 'core-mounted', 'core-dp', 'mission-status-untouched', 'transform-request', 'transform-progress',
            'player-core', 'player-frame', 'player-restored', 'core-ai-alive',
            'transform-completed', 'transform-restored', 'core-eject', 'core-independent',
            'core-redock', 'core-reattached', 'core-threshold-eject', 'core-threshold-redock',
            'threshold-not-repeated', 'frame-destroyed', 'core-survived', 'core-event-count'}


def require(condition, reason):
    if not condition:
        raise RuntimeError(reason)


def write_json(path, obj):
    tmp = path.with_name(path.name + '.tmp')
    tmp.write_text(json.dumps(obj, ensure_ascii=False, indent=2), encoding='utf8')
    # Windows readers can briefly lock the previous report while we publish the PID.
    for attempt in range(11):
        try:
            tmp.replace(path)
            return
        except PermissionError:
            if attempt == 10:
                raise
            time.sleep(.1)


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
    shutil.copyfile(LAB_SOURCE / 'scripts/background.py', script.with_name('background.py'))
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


def mission_files(bridge, game, campaign):
    data = bridge / 'data'
    settings = data / 'config/settings.json'
    config = json.loads(settings.read_text(encoding='utf-8-sig'))
    (data / 'variants').mkdir()
    if campaign:
        driver = 'data.scripts.testlab.CompositeEngagementCheck'
        info = bridge / 'mod_info.json'
        write_json(info, {**json.loads(info.read_text(encoding='utf-8-sig')), 'modPlugin': driver})
        config['plugins']['mechlib_test_combat'] = driver + '$Combat'
        write_json(settings, config)
        (data / 'campaign').mkdir()
        shutil.copyfile(LAB_SOURCE / 'bridge/mod/data/campaign/rules.csv', data / 'campaign/rules.csv')
        return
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
    write_json(data / 'variants/mechlib_flight_astral.variant', host)


def write_row(path, row):
    path.parent.mkdir(exist_ok=True)
    with path.open('w', newline='', encoding='utf-8') as table:
        writer = csv.DictWriter(table, fieldnames=list(row))
        writer.writeheader()
        writer.writerow(row)


def flight_units(bridge, game, mech, example, campaign):
    """Only the staged bridge and example receive test registrations and stock-derived fixtures."""
    data = bridge / 'data'
    stock = game / 'starsector-core/data'
    identity = 'mechlib_flight_identity'
    with (mech / 'data/hullmods/hull_mods.csv').open(encoding='utf-8-sig', newline='') as table:
        card = next(row for row in csv.DictReader(table) if row['id'] == 'mechlib_mobile_suit')
    card.update(id=identity, name='Flight identity', script=f'data.missions.{MISSION}.MissionDefinition$DerivedIdentity')
    write_row(data / 'hullmods/hull_mods.csv', card)
    skin_path = example / 'data/hulls/skins/mechlib_example_leader.skin'
    skin = json.loads(skin_path.read_text(encoding='utf-8-sig'))
    skin['builtInMods'][skin['builtInMods'].index('mechlib_mobile_suit')] = identity
    write_json(skin_path, skin)

    # Only the staged example squad opts into destroyers. The test hull belongs to the bridge.
    config_path = example / 'data/config/example/registration.json'
    config = json.loads(config_path.read_text(encoding='utf-8-sig'))
    config['squadAllowedHullSizes'] = ['FRIGATE', 'DESTROYER']
    write_json(config_path, config)

    frame = 'mechlib_flight_frame'
    hull = json.loads((stock / 'hulls/enforcer.ship').read_text(encoding='utf-8-sig'))
    require(hull['hullId'] == 'enforcer' and (stock / 'variants/lasher/lasher_Standard.variant').is_file(),
            'Unexpected composite test inputs')
    hull.update(hullId=frame, hullName='Flight frame', builtInMods=['mechlib_composite_frame'])
    modules = [{'CORE': 'lasher_Standard'}]
    if campaign:
        # Track the second slot, with finite Harpoon ammo, and keep an unrelated sibling as a control.
        hull['weaponSlots'].append(dict(id='AUX', type='STATION_MODULE', mount='TURRET', size='MEDIUM',
                                        angle=0, arc=0, locations=[0, 120]))
        modules = [{'AUX': 'lasher_PD'}, {'CORE': 'lasher_CS'}]
    hull['weaponSlots'].append(dict(id='CORE', type='STATION_MODULE', mount='TURRET', size='MEDIUM',
                                    angle=0, arc=0, locations=[0, 0]))
    with (stock / 'hulls/ship_data.csv').open(encoding='utf-8-sig', newline='') as table:
        row = next(row for row in csv.DictReader(table) if row['id'] == 'enforcer')
    row.update(name='Flight frame', id=frame, hints='SHIP_WITH_MODULES, UNBOARDABLE, HIDE_IN_CODEX',
               tags='restricted, no_drop, no_dealer, no_derelict, no_autofit',
               **{'codex variant id': '', 'number': ''})
    write_row(data / 'hulls/ship_data.csv', row)
    write_json(data / f'hulls/{frame}.ship', hull)
    write_json(data / f'variants/{frame}_Test.variant', dict(
        displayName='Flight frame', variantId=f'{frame}_Test', hullId=frame, hullMods=[], goalVariant=False,
        fluxVents=5, fluxCapacitors=5, modules=modules,
        weaponGroups=[dict(mode='LINKED', autofire=False, weapons={'WS 001': 'arbalest', 'WS 002': 'heavymg'})]))
    if campaign:
        # Identical geometry and equipment. Only the second model opts into independent survival.
        keep = frame + '_keep'
        write_json(data / f'hulls/{keep}.ship', dict(hull, hullId=keep))
        variant = json.loads((data / f'variants/{frame}_Test.variant').read_text(encoding='utf8'))
        write_json(data / f'variants/{keep}_Test.variant', dict(variant, hullId=keep, variantId=keep+'_Test'))
        with (data / 'hulls/ship_data.csv').open('a', newline='', encoding='utf-8') as table:
            csv.DictWriter(table, fieldnames=list(row)).writerow(dict(row, id=keep))
    # A separate original destroyer tests getSourceMod() and the actual ship-creation callback.
    # It has no squad or officer. Keep its base DP within the example leader's allowance.
    test_id = 'mechlib_flight_destroyer'
    destroyer = json.loads((stock / 'hulls/enforcer.ship').read_text(encoding='utf-8-sig'))
    destroyer.update(hullId=test_id, hullName='Flight destroyer', builtInMods=['mechlib_mobile_suit'])
    write_json(data / f'hulls/{test_id}.ship', destroyer)
    row.update(name='Flight destroyer', id=test_id, hints='UNBOARDABLE, HIDE_IN_CODEX',
               **{'tech/manufacturer': 'MechLib', 'supplies/rec': '3'})
    with (data / 'hulls/ship_data.csv').open('a', newline='', encoding='utf-8') as table:
        csv.DictWriter(table, fieldnames=list(row)).writerow(row)
    write_json(data / f'variants/{test_id}_Test.variant', dict(
        displayName='Flight destroyer', variantId=f'{test_id}_Test', hullId=test_id, hullMods=[],
        goalVariant=False, fluxVents=5, fluxCapacitors=5, weaponGroups=[]))
    registry = data / 'config/mechlib'
    write_row(registry / 'providers.csv', dict(modId='moci_test_bridge', config='data/config/mechlib/flight.json'))
    write_json(registry / 'flight.json', {
        'mobileSuitHullmods': [identity],
        'atmosphereHullmods': [identity],
        'fighterCollisionAllowedHullSizes': ['DESTROYER'],
        'transformProfiles': {
            frame: dict(initialMode='soldier', modes=[
                dict(id='soldier'), dict(id='fighter', transitionTime=.5, disabledSlots=['WS 001'],
                                         statPercent={'maxSpeed': 20})]),
            'mechlib_example_leader': dict(initialMode='fighter', dockingMode='soldier', turretMode='soldier',
                                           modes=[dict(id='soldier'), dict(id='fighter')])},
        'compositeProfiles': {frame: dict(moduleSlotId='CORE', manualEject=True, coreDependent=True,
                                          ejectHullFraction=.25, allowRedock=True, coreDeploymentPoints={'lasher': 2})}})
    if campaign:
        config = json.loads((registry / 'flight.json').read_text(encoding='utf8'))
        config['compositeProfiles'][keep] = dict(config['compositeProfiles'][frame], keepCoreOnFrameLoss=True)
        write_json(registry / 'flight.json', config)


def stage(root, run, cfg, game, jdk, campaign=False, damaged=False):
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
    mission_files(bridge, game, campaign)
    jar = bridge / 'jars' / lab.JAR
    jar.parent.mkdir()
    mech = run / 'mods/moci_mechlib'
    example = run / 'mods/mechlib_example'
    require((example / 'data/variants/mechlib_example_leader_Test.variant').is_file(), 'Missing example variant')
    flight_units(bridge, game, mech, example, campaign)
    if campaign:
        shutil.copyfile(HERE / 'CompositeEngagementCheck.java', lab.BRIDGE / 'mechlib/src/CompositeEngagementCheck.java')
    lab.build(game, jdk, None, mech / lab.MECH_JAR, destination=jar)
    with zipfile.ZipFile(jar) as z:
        names = set(z.namelist())
        if campaign:
            require('data/scripts/testlab/CompositeEngagementCheck$Combat.class' in names, 'Missing campaign driver')
        for cls in ('MissionDefinition', 'MissionDefinition$Title', 'MissionDefinition$DerivedIdentity', 'FlightCheck'):
            require(f'data/missions/{MISSION}/{cls}.class' in names, f'Missing {cls}')
        require('data/scripts/testlab/MechLibBridge.class' in names and
                'data/scripts/testlab/Moci_TestBridge.class' not in names, 'Wrong bridge profile')
    manifest = dict(run=run.name, mods=list(mods), heapMiB=lab.validate_heap(cfg.get('heapMiB', 4096)),
                    mission=MISSION, campaign=campaign, damaged=damaged, **lab.mech_inputs(mech),
                    exampleSha256=lab.fingerprint(example),
                    bridgeSha256=lab.sha256(jar), bridgeResources=lab.fingerprint(bridge / 'data'),
                    labScriptSha256=lab.sha256(Path(lab.__file__)),
                    backgroundSha256=lab.sha256(Path(lab.__file__).with_name('background.py')))
    write_json(run / 'manifest.json', manifest)
    return lab, manifest


def read_receipt(path):
    # Starsector deletes the previous file and renames its .inprogress copy. A normal Windows
    # open() denies FILE_SHARE_DELETE and can make the game fail that replacement mid-sample.
    import _winapi
    import msvcrt
    share_read_write_delete = 0x01 | 0x02 | 0x04
    handle = _winapi.CreateFile(str(path), _winapi.GENERIC_READ, share_read_write_delete, 0,
                                _winapi.OPEN_EXISTING, 0, 0)
    try:
        fd = msvcrt.open_osfhandle(handle, os.O_RDONLY | os.O_BINARY)
    except OSError:
        _winapi.CloseHandle(handle)
        raise
    with os.fdopen(fd, 'rb') as stream:
        raw = stream.read()
    return json.loads(raw.decode('utf-8-sig'))


def latest(common, prefix, valid):
    frames = []
    for i in (0, 1):
        try:
            item = read_receipt(common / f'{prefix}{i}.json.data')
            if valid(item):
                frames.append(item)
        except (FileNotFoundError, PermissionError, UnicodeError, json.JSONDecodeError):
            pass  # Double-buffered game files can briefly be incomplete.
    return max(frames, key=lambda frame: frame['sequence'], default=None)


def validate(frame, run_id, damaged):
    require(frame.get('run') == run_id and frame.get('mission') == MISSION, 'Foreign flight receipt')
    require(frame.get('result') == 'passed' and frame.get('failures') == [], f"Battle failed: {frame.get('failures')}")
    missing = REQUIRED - set(frame['checks'])
    require(not missing, f'Missing checks: {sorted(missing)}')
    if damaged:
        require({'damaged-leader', 'damaged-frame'} <= set(frame['checks'])
                and frame['leaderHull'] == 'mechlib_example_leader_default_D'
                and frame['frameHull'] == 'mechlib_flight_frame_default_D', 'Missing damaged flight units')
    else:
        require(frame['leaderHull'] == 'mechlib_example_leader' and frame['frameHull'] == 'mechlib_flight_frame',
                'Unexpected changes to the intact flight units')
    order = iter(e['event'] for e in frame['events'])
    for label in ('deployed', 'docked', 'turret-released', 'refit-request', 'APPROACHING', 'REPAIRING',
                  'TAKING_OFF', 'COMPLETED', 'release-checked'):
        require(label in order, f'Missing or out-of-order event: {label}')
    by_event = {event['event']: event for event in frame['events']}
    for name, unit in [('player-core', 'core'), ('player-frame', 'frame'), ('player-restored', 'host')]:
        require(by_event[name]['player'] == frame[unit], f'Wrong player ship at {name}')
    phases = [event for event in frame['events'] if event['event'].startswith('frame-')]
    require([event['framePhase'] for event in phases] ==
            ['transforming', 'separate', 'mounted', 'threshold', 'lethal', 'destroyed', 'done']
            and all(event['core'] == frame['core'] for event in phases), 'Unexpected core sequence')
    require(not frame['frameAlive'] and frame['coreAlive'] and frame['coreAI'] and not frame['coreParent']
            and frame['ejects'] == 4 and frame['redocks'] == 3 and frame['modeChanges'] == 2,
            'Incomplete composite flight')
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


def watch(run, handle, report):
    import _winapi
    common = run / 'saves/common'
    campaign = report['manifest']['campaign']
    sent = False
    deadline = time.monotonic() + 150
    last = 0
    while time.monotonic() < deadline:
        if _winapi.WaitForSingleObject(handle, 0) != _winapi.WAIT_TIMEOUT:
            raise RuntimeError(f'Flight JVM exited with {_winapi.GetExitCodeProcess(handle)}')
        error = common / 'mechlib_flight_error.txt.data'
        if error.exists():
            raise RuntimeError(error.read_text(encoding='utf8'))
        if not sent:
            title = latest(common, 'moci_lab_', lambda x: x.get('phase') == 'TITLE' and x.get('mechlibReady')
                           and 0 <= time.time() * 1000 - x['timeMs'] < 4000)
            if title:
                require(title['mociEnabled'] is False and MODS <= set(title['versions']), 'Wrong title registry')
                report['title'] = title
                start = f"moci_lab_start_{title['session']}" if campaign else 'mechlib_flight_start'
                write_json(common / f'{start}.json.data', {'run': run.name, 'session': title['session'],
                                                          'damaged': report['manifest']['damaged'],
                                                          'deadline': int(time.time() * 1000) + 12000})
                sent = True
                print('Starting test campaign.' if campaign else 'Standalone title ready. Requested flight mission.', flush=True)
                deadline = time.monotonic() + 300
        elif campaign:
            frame = latest(common, 'mechlib_engagement_', lambda x: x.get('run') == run.name)
            if frame and frame['sequence'] > last:
                last = frame['sequence']
                report['battle'] = frame
                print(frame['phase'], frame['result'], frame.get('failures'), flush=True)
                if frame['result'] != 'running':
                    require(frame['result'] == 'passed' and not frame['failures'], 'Engagement failed')
                    require(frame['phase'] == 'complete' and frame['rounds'] == 2, 'Missing second engagement')
                    require({'beforeLosses1', 'beforeLosses2', 'campaign1', 'campaign2', 'reload-separate',
                             'reload-frameFirst', 'reload-lost', 'reload-coreFirst', 'reload-redocked',
                             'vanillaRecovery', 'recovered', 'retained-independent', 'retained-restore',
                             'retained-lostLater', 'retained-recoverBoth'} <= set(frame['samples']),
                            'Missing campaign status samples')
                    for name in ('separate', 'redocked', 'disabled'):
                        row = frame['samples']['campaign1'][name]
                        require(row['hullId'] == 'mechlib_flight_frame_default_D'
                                and row['dParent'] == 'mechlib_flight_frame', f'Missing D-hull in {name}')
                    return
        else:
            frame = latest(common, 'mechlib_flight_', lambda x: x.get('run') == run.name and x.get('mission') == MISSION)
            if frame and frame['sequence'] > last:
                last = frame['sequence']
                report['battle'] = frame
                print(f"{frame['seconds']:6.1f}s {frame['phase']} {frame.get('state')} wings={len(frame.get('wingmen', []))} "
                      f"docked={frame.get('docked')} reserved={frame.get('reserved')} hp={frame.get('hull')}", flush=True)
                if frame['result'] != 'running':
                    validate(frame, run.name, report['manifest']['damaged'])
                    return
        time.sleep(.2)
    raise TimeoutError('No final test receipt' if sent else 'Standalone title timeout')


def launch_private(lab, game, run, report):
    """Keep the verified process handle open, so shutdown cannot affect a reused PID."""
    import _winapi
    spec = importlib.util.spec_from_file_location('flight_background', Path(lab.__file__).with_name('background.py'))
    background = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(background)
    started = {}

    def start(args, cwd, log):
        require(not started and cwd == run / 'starsector-core' and Path(args[0]) == game / 'jre/bin/javaw.exe'
                and f'-Dmoci.testlab.run={run.name}' in args and args[-1] == 'com.fs.starfarer.StarfarerLauncher',
                'Unexpected launcher invocation')
        command = [args[0], '-XX:-UsePerfData', f'-Djava.io.tmpdir={run.parent}', f'-Duser.home={run.parent}', *args[1:]]
        pid, desktop = background.launch_background(command, cwd, log)
        started.update(pid=pid, desktop=desktop, command=subprocess.list2cmdline(command))
        return pid, desktop

    with patch.dict(sys.modules, {'background': SimpleNamespace(launch_background=start)}):
        lab.launch(game, run, visible=False)
    pid = int((run / 'launcher.pid').read_text(encoding='ascii'))
    manifest = json.loads((run / 'manifest.json').read_text(encoding='utf-8'))
    require(manifest['run'] == run.name and manifest['displayMode'] == 'background'
            and manifest['desktop'] == started['desktop'] and pid == started['pid'], 'Unexpected flight process')
    report.update(manifest=manifest, childPid=pid)
    # PROCESS_QUERY_LIMITED_INFORMATION | PROCESS_TERMINATE. Operate only through this handle.
    handle = _winapi.OpenProcess(_winapi.SYNCHRONIZE | 0x1000 | 0x0001, False, pid)
    try:
        query = ('[Console]::OutputEncoding = [System.Text.Encoding]::UTF8; '
                 f'Get-CimInstance -ClassName Win32_Process -Filter "ProcessId = {pid}" | '
                 'Select-Object ProcessId, ParentProcessId, ExecutablePath, CommandLine | ConvertTo-Json -Compress')
        result = subprocess.run(['powershell.exe', '-NoProfile', '-NonInteractive', '-Command', query],
                                capture_output=True, check=True, timeout=20, creationflags=subprocess.CREATE_NO_WINDOW)
        process = json.loads(result.stdout.decode('utf-8-sig'))
        require(process['ProcessId'] == pid and process['ParentProcessId'] == os.getpid()
                and Path(process['ExecutablePath']).resolve() == (game / 'jre/bin/javaw.exe').resolve()
                and process['CommandLine'] == started['command'], 'Refusing to control unverified flight JVM')
        report['processVerified'] = True
        return handle
    except BaseException:
        _winapi.CloseHandle(handle)
        raise


def live(lab, game, run, manifest):
    import _winapi
    reports = HERE / 'reports'
    require(reports.resolve() == reports, 'Redirected reports directory')
    out = reports / run.name
    out.mkdir(parents=True)
    print('Flight report:', out / 'report.json', flush=True)
    report = {'manifest': manifest, 'result': 'failed'}
    write_json(out / 'report.json', {**report, 'result': 'running'})
    handle = None

    try:
        print('Copying private core resources...', flush=True)
        for folder in ('data', 'graphics', 'sounds'):
            shutil.copytree(game / 'starsector-core' / folder, run / 'starsector-core' / folder)
        handle = launch_private(lab, game, run, report)
        write_json(out / 'report.json', {**report, 'result': 'running'})
        watch(run, handle, report)
        report['result'] = 'passed'
    except (Exception, KeyboardInterrupt) as exc:
        report['failure'] = str(exc) or type(exc).__name__
    finally:
        if handle is not None:
            try:
                if _winapi.WaitForSingleObject(handle, 0) == _winapi.WAIT_TIMEOUT:
                    _winapi.TerminateProcess(handle, 0)
                report['processStopped'] = _winapi.WaitForSingleObject(handle, 15000) == _winapi.WAIT_OBJECT_0
                if not report['processStopped']:
                    report.update(result='failed', failure='Flight JVM shutdown timeout')
            finally:
                _winapi.CloseHandle(handle)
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
    global LAB_SOURCE
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--check', action='store_true', help='stage and compile only (default)')
    mode.add_argument('--run', action='store_true', help='launch one private game after Full has ended')
    parser.add_argument('--lab-root', type=Path, default=LAB_SOURCE, help='Lab checkout with matching bridge and lab.local.json')
    scenario = parser.add_mutually_exclusive_group()
    scenario.add_argument('--campaign', action='store_true', help='exercise intact and damaged frames across engagements')
    scenario.add_argument('--d-hulls', action='store_true', help='deploy a damaged skin leader and damaged composite frame')
    args = parser.parse_args()
    LAB_SOURCE = args.lab_root.resolve(strict=True)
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
        lab, manifest = stage(root, run, cfg, game, jdk, args.campaign, args.d_hulls)
        print('Standalone staging and compilation passed, MechLib SHA-256', manifest['mechlibSha256'])
        if args.run:
            return live(lab, game, run, manifest)
        print('Offline check only. No game launched.')
        return 0


if __name__ == '__main__':
    sys.exit(main())
