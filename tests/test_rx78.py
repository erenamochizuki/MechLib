"""Run the RX-78-2 offline checks. Set --lib to a directory with the game jars."""
import argparse
from pathlib import Path
import os
import subprocess
import tempfile
from check_package import ROOT, verify


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--lib', type=Path, default=ROOT.parent / 'Moci/lib')
    parser.add_argument('--moci', type=Path, help='Optional mod for ID and class collision checks')
    args = parser.parse_args()
    verify(ROOT, args.moci)
    game_jars = ('starfarer.api.jar', 'starfarer_obf.jar', 'fs.common_obf.jar', 'fs.sound_obf.jar',
                 'lwjgl.jar', 'lwjgl_util.jar', 'log4j-1.2.9.jar', 'json.jar')
    jars = [ROOT / 'jars/MechLib.jar', *(args.lib.resolve() / name for name in game_jars)]
    with tempfile.TemporaryDirectory() as folder:
        cp = os.pathsep.join([folder, *map(str, jars)])
        subprocess.run(['javac', '--release', '17', '-proc:none', '-encoding', 'UTF-8', '-cp', cp,
                        '-d', folder, ROOT / 'tests/Rx78Regression.java',
                        ROOT / 'data/missions/MechLib_RX78/MissionDefinition.java'], check=True)
        subprocess.run(['java', '-cp', cp, 'org.moci.mechlib.tests.Rx78Regression'], check=True)


if __name__ == '__main__':
    main()
