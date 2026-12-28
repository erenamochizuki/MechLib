from pathlib import Path
import os,shutil,subprocess
root=Path(__file__).resolve().parents[1]
parser=None
lib=root/'lib' if (root/'lib/starfarer.api.jar').is_file() else root.parent/'Moci/lib'
jar=(root/'jars/MechLib.jar').resolve()
deps=[jar,*(lib/n for n in ('starfarer.api.jar','starfarer_obf.jar','fs.common_obf.jar','fs.sound_obf.jar','lwjgl.jar','lwjgl_util.jar','log4j-1.2.9.jar','json.jar'))]
for p in deps:
 if not p.is_file(): raise SystemExit('Missing '+str(p))
java=shutil.which('java');javac=shutil.which('javac')
cp=os.pathsep.join(map(str,deps))
import tempfile
with tempfile.TemporaryDirectory(prefix='mechlib-aura-') as d:
 subprocess.run([javac,'--release','17','-encoding','UTF-8','-proc:none','-sourcepath',d,'-cp',cp,'-d',d,str(root/'docs/AuraExample.java'),str(root/'tests/AuraRegression.java')],check=True,cwd=root)
 subprocess.run([java,'-Djava.awt.headless=true','-Dfile.encoding=UTF-8','-cp',d+os.pathsep+cp,'org.moci.mechlib.tests.AuraRegression'],check=True,cwd=root)
