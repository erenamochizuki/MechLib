from pathlib import Path
import os
import shutil
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
lib = root / 'lib' if (root / 'lib/starfarer.api.jar').is_file() else root.parent / 'Moci/lib'
jar = (root / 'jars/MechLib.jar').resolve()
deps = [jar, *(lib / name for name in (
    'starfarer.api.jar', 'starfarer_obf.jar', 'fs.common_obf.jar', 'lwjgl.jar',
    'lwjgl_util.jar', 'log4j-1.2.9.jar', 'json.jar'))]
for path in deps:
    if not path.is_file():
        raise SystemExit('Missing ' + str(path))
javac = shutil.which('javac')
java = shutil.which('java')
classpath = os.pathsep.join(map(str, deps))
with tempfile.TemporaryDirectory(prefix='mechlib-carrier-query-') as directory:
    output = Path(directory)
    subprocess.run([
        javac, '--release', '17', '-encoding', 'UTF-8', '-proc:none', '-sourcepath', directory,
        '-cp', classpath, '-d', directory, str(root / 'tests/CarrierQueryRegression.java')
    ], check=True, cwd=root)
    subprocess.run([
        java, '-Djava.awt.headless=true', '-Dfile.encoding=UTF-8', '-cp', str(output) + os.pathsep + classpath,
        'org.moci.mechlib.tests.CarrierQueryRegression'
    ], check=True, cwd=root)
