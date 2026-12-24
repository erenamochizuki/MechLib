"""Run combat pairing and campaign swap checks against an existing MechLib JAR with JDK 17."""
import argparse
import os
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory

ROOT = Path(__file__).resolve().parents[1]
JARS = ('starfarer.api', 'starfarer_obf', 'fs.common_obf', 'fs.sound_obf', 'lwjgl',
        'lwjgl_util', 'log4j-1.2.9', 'json', 'LazyLib', 'MagicLib')
SUITES = ('CompositeRegression', 'CompositeCampaignRegression')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jar', type=Path, default=ROOT / 'jars/MechLib.jar')
    parser.add_argument('--lib', type=Path, default=ROOT / 'lib' if (ROOT / 'lib/starfarer.api.jar').is_file()
                        else ROOT.parent / 'Moci/lib')
    args = parser.parse_args()
    dependencies = [args.jar, *(args.lib / (name + '.jar') for name in JARS)]
    for path in dependencies:
        if not path.is_file():
            parser.error(f'Missing JAR {path}')
    cp = os.pathsep.join(str(p.resolve()) for p in dependencies)
    with TemporaryDirectory(prefix='mechlib-composite-') as tmp:
        sources = [str(ROOT / 'tests' / (suite + '.java')) for suite in SUITES]
        subprocess.run(['javac', '--release', '17', '-proc:none', '-encoding', 'UTF-8', '-cp', cp,
                        '-sourcepath', tmp, '-d', tmp, *sources], check=True)
        # Starsector 0.98a BasicShipAI uses the same verifier setting as the turret regression.
        for suite in SUITES:
            subprocess.run(['java', '-Xverify:none', '-Djava.awt.headless=true', '-cp', tmp + os.pathsep + cp,
                            'org.moci.mechlib.tests.' + suite], check=True)


if __name__ == '__main__':
    main()
