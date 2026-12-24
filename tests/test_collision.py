#!/usr/bin/env python3
"""Run identity, atmosphere and funnel checks against an existing MechLib JAR.

python tests/test_collision.py [--jar jars/MechLib.jar] [--lib /path/to/game/jars]
Requires a JDK 17+ on PATH. Only test classes are compiled, into a temporary directory.
"""
import argparse
import os
from pathlib import Path
import shutil
import subprocess
from tempfile import TemporaryDirectory

ROOT = Path(__file__).resolve().parents[1]
SUITES = ('CollisionRegression', 'AtmosphereRegression', 'FunnelRegression')
# Avoid wildcard classpaths: a mod or an older engine in the same directory can mask errors.
GAME_JARS = ('starfarer.api.jar', 'starfarer_obf.jar', 'fs.common_obf.jar', 'fs.sound_obf.jar',
             'lwjgl.jar', 'lwjgl_util.jar', 'log4j-1.2.9.jar', 'json.jar')


def main():
    local = ROOT / 'lib'
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jar', type=Path, default=ROOT / 'jars/MechLib.jar')
    parser.add_argument('--lib', type=Path, default=local if (local / 'starfarer.api.jar').is_file()
                        else ROOT.parent / 'Moci/lib')
    args = parser.parse_args()
    jar = args.jar.resolve()
    dependencies = [jar, *(args.lib.resolve() / name for name in GAME_JARS)]
    for file in dependencies:
        if not file.is_file():
            parser.error(f'Missing dependency: {file}')
    javac, java = shutil.which('javac'), shutil.which('java')
    if not javac or not java:
        parser.error('A JDK 17 or newer with java and javac on PATH is required.')

    print(f'Testing {jar}', flush=True)
    sources = [str(ROOT / 'tests' / (suite + '.java')) for suite in SUITES]
    classpath = os.pathsep.join(map(str, dependencies))
    with TemporaryDirectory(prefix='mechlib-collision-') as output:
        subprocess.run([javac, '--release', '17', '-encoding', 'UTF-8', '-proc:none', '-sourcepath', output,
                        '-cp', classpath, '-d', output, *sources], check=True, cwd=ROOT)
        for suite in SUITES:
            subprocess.run([java, '-Djava.awt.headless=true', '-Dfile.encoding=UTF-8',
                            '-cp', output + os.pathsep + classpath, 'org.moci.mechlib.tests.' + suite,
                            str(jar)], check=True, cwd=ROOT)


if __name__ == '__main__':
    main()
