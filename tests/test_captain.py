"""Run captain aura regression against a built JAR. --baseline compares calls with a previous JAR.

python tests/test_captain.py [--jar jars/MechLib.jar] [--baseline path/to/previous.jar]
Each JAR runs in its own JVM. The fixture always compiles against the older API when comparing.
"""
import argparse
import os
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory

from test_collision import GAME_JARS, ROOT


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    local = ROOT / 'lib'
    parser.add_argument('--lib', type=Path, default=local if (local / GAME_JARS[0]).is_file()
                        else ROOT.parent / 'Moci/lib')
    parser.add_argument('--jar', type=Path, default=ROOT / 'jars/MechLib.jar')
    parser.add_argument('--baseline', type=Path)
    args = parser.parse_args()
    api = [str((args.lib / name).resolve(strict=True)) for name in GAME_JARS]
    target = args.jar.resolve(strict=True)
    baseline = args.baseline.resolve(strict=True) if args.baseline else None
    with TemporaryDirectory(prefix='mechlib-captain-') as classes:
        def cp(jar):
            return os.pathsep.join([classes, str(jar), *api])

        subprocess.run(['javac', '--release', '17', '-proc:none', '-encoding', 'UTF-8',
                        '-sourcepath', classes, '-cp', cp(baseline or target), '-d', classes,
                        'tests/CaptainRegression.java'], check=True, cwd=ROOT)
        for jar, mode in ([(baseline, 'counts')] if baseline else []) + [(target, 'test')]:
            print(f'{mode}: {jar}', flush=True)
            subprocess.run(['java', '-Djava.awt.headless=true', '-Dfile.encoding=UTF-8',
                            '-cp', cp(jar), 'org.moci.mechlib.tests.CaptainRegression',
                            str(jar), mode], check=True, cwd=ROOT)


if __name__ == '__main__':
    main()
