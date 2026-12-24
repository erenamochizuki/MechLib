#!/usr/bin/env python3
"""Compile the turret and transformation tests and run them against an existing MechLib JAR."""
import argparse
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
from tempfile import TemporaryDirectory

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
GAME_JARS = ('starfarer.api.jar', 'starfarer_obf.jar', 'fs.common_obf.jar', 'fs.sound_obf.jar',
             'lwjgl.jar', 'lwjgl_util.jar', 'log4j-1.2.9.jar', 'json.jar', 'LazyLib.jar', 'MagicLib.jar')
SUITES = ('TurretRegression', 'TransformRegression')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    local = ROOT / 'lib'
    parser.add_argument('--lib', type=Path, default=local if (local / GAME_JARS[0]).is_file()
                        else ROOT.parent / 'Moci/lib', help='Game, LazyLib and MagicLib JAR directory')
    parser.add_argument('--jar', type=Path, default=ROOT / 'jars/MechLib.jar')
    parser.add_argument('--jdk', type=Path, default=os.environ.get('JAVA_HOME'), help='JDK 17 home')
    args = parser.parse_args()
    jar = args.jar.resolve()
    dependencies = [jar, *(args.lib.resolve() / name for name in GAME_JARS)]
    for path in dependencies:
        if not path.is_file():
            parser.error(f'Missing JAR {path}')
    jdk_bin = str(args.jdk.resolve() / 'bin') if args.jdk else None
    javac = shutil.which('javac', path=jdk_bin)
    java = shutil.which('java', path=str(Path(javac).parent)) if javac else None
    if not java:
        parser.error('Set --jdk to a JDK 17 installation with java and javac.')

    digest = hashlib.sha256(jar.read_bytes()).hexdigest()
    print(f'Testing {jar}\nSHA-256 {digest}', flush=True)
    cp = os.pathsep.join(map(str, dependencies))
    with TemporaryDirectory(prefix='mechlib-turret-') as tmp:
        # Keep the project source tree and any precompiled classes out of both searches.
        sources = [str(HERE / (name + '.java')) for name in ('TurretFixture', *SUITES)]
        subprocess.run([javac, '--release', '17', '-encoding', 'UTF-8', '-proc:none', '-implicit:none',
                        '-sourcepath', tmp, '-cp', cp, '-d', tmp, *sources], cwd=tmp, check=True)
        # Starsector 0.98a BasicShipAI's obfuscated class names require the game's verifier setting.
        for suite in SUITES:
            subprocess.run([java, '-Xverify:none', '-Djava.awt.headless=true', '-Dfile.encoding=UTF-8',
                            '-cp', tmp + os.pathsep + cp, 'org.moci.mechlib.tests.turret.' + suite,
                            str(jar)], cwd=tmp, check=True)
    if hashlib.sha256(jar.read_bytes()).hexdigest() != digest:
        raise SystemExit('The JAR changed during the run. Repeat with a stable build.')


if __name__ == '__main__':
    main()
