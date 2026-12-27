"""Compile once, then load the same MechLib JAR and tests in a fresh JVM per Starsector core."""
import argparse
import hashlib
import os
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory

ROOT = Path(__file__).resolve().parents[1]
ENGINE = ('starfarer.api', 'starfarer_obf', 'fs.common_obf', 'fs.sound_obf', 'lwjgl', 'lwjgl_util',
          'log4j-1.2.9', 'json', 'xstream-1.4.10')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jar', type=Path, default=ROOT / 'jars/MechLib.jar')
    parser.add_argument('--core', action='append', type=Path, help='starsector-core directory, repeat for each build')
    args = parser.parse_args()
    jar = args.jar.resolve()
    digest = hashlib.sha256(jar.read_bytes()).hexdigest()
    print('MechLib SHA-256', digest, flush=True)
    with TemporaryDirectory(prefix='mechlib-engine-') as temp:
        for index, core in enumerate(args.core or [ROOT.parent / 'Moci/lib']):
            print('Engine', core, flush=True)
            deps = [jar, *((core / (name + '.jar')).resolve(strict=True) for name in ENGINE)]
            cp = os.pathsep.join(map(str, deps))
            if index == 0:
                subprocess.run(['javac', '--release', '17', '-encoding', 'UTF-8', '-proc:none',
                                '-cp', cp, '-d', temp, ROOT / 'tests/EngineCompatibility.java'], check=True, cwd=temp)
            subprocess.run(['java', '-noverify', '-Dfile.encoding=UTF-8', '-Djava.awt.headless=true',
                            '-cp', temp + os.pathsep + cp, 'org.moci.mechlib.tests.EngineCompatibility'],
                           check=True, cwd=temp)
    if hashlib.sha256(jar.read_bytes()).hexdigest() != digest:
        raise SystemExit('JAR changed during compatibility checks')


if __name__ == '__main__':
    main()
