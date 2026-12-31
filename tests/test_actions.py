"""Real released-client binary/source compatibility and action arbitration tests."""
from pathlib import Path
import os
import subprocess
import tempfile
import zipfile

root = Path(__file__).resolve().parents[1]
lib = root.parent / 'Moci/lib'
deps = [lib / (name+'.jar') for name in ('starfarer.api','starfarer_obf','fs.common_obf',
        'fs.sound_obf','lwjgl','lwjgl_util','log4j-1.2.9','json')]
jar = root / 'jars/MechLib.jar'
tests = root / 'tests'
with tempfile.TemporaryDirectory(prefix='mechlib-actions-') as out:
    def compile_with(library, *names):
        cp = os.pathsep.join(map(str,[library,*deps]))
        subprocess.run(['javac','--release','17','-encoding','UTF-8','-proc:none','-sourcepath',out,
                        '-cp',cp,'-d',out,*(tests/name for name in names)],check=True)

    def run(name):
        cp = os.pathsep.join(map(str,[out,jar,*deps]))
        subprocess.run(['java','-Djava.awt.headless=true','-cp',cp,'org.moci.mechlib.tests.'+name],check=True)

    old = root / 'releases/v1.4.3/MechLib-1.4.3-0.98a-RC8.zip'
    if old.is_file():
        with zipfile.ZipFile(old) as archive:
            source = next(x for x in archive.namelist() if x.endswith('jars/MechLib.jar'))
            client_jar = Path(out) / '1.4.3.jar'
            client_jar.write_bytes(archive.read(source))
        compile_with(client_jar,'AuraRegression.java','LegacyActionClient.java')
        run('LegacyActionClient')
        run('AuraRegression')
        print('1.4.3 compiled client executed with current JAR')
    else:
        print('1.4.3 binary comparison skipped, release ZIP missing')
    compile_with(jar,'AuraRegression.java','ActionRegression.java','LegacyActionClient.java')
    run('LegacyActionClient')
    run('AuraRegression')
    run('ActionRegression')
