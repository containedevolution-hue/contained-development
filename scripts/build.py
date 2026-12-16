import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys
import urllib.request
import zipfile
from profiles import generate

root = Path(__file__).resolve().parents[1]
os.chdir(root)
work = root / 'build'
work.mkdir(exist_ok=True)
tools = Path(os.environ['ANDROID_HOME']) / 'build-tools' / '35.0.0'
android = tools.parent.parent / 'platforms/android-35/android.jar'
source = root / 'upstream/MobileSlicer'
def run(*args):
    subprocess.run([str(a) for a in args],check=True)
def tool(name):
    return tools / (name + ('.bat' if name in ('d8','apksigner') else '.exe') if os.name == 'nt' else name)
def main():
    apk = work / 'MobileSlicer.apk'
    if not apk.exists():
        urllib.request.urlretrieve('https://github.com/MobileSlicerApp/MobileSlicer/releases/download/v0.1.4-beta/MobileSlicer-0.1.4-beta-v7.apk',apk)
    if hashlib.file_digest(apk.open('rb'),'sha256').hexdigest() != '41ce2afc26abbaadf99ba3d731af7ada9a8d72037faceb0929a6bb9354bf9ae2':
        raise ValueError('Upstream release checksum mismatch')
    assets = work/'assets'
    shutil.copytree('assets',assets,dirs_exist_ok=True)
    shutil.copytree(source/'android-app/app/src/main/assets/orca-resources/info',assets/'info',dirs_exist_ok=True)
    shutil.copyfile(source/'vendor/orcaslicer/resources/profiles/Flashforge/Flashforge Adventurer 5M Pro_cover.png', assets/'adventurer-5m-pro.png')
    notices = assets/'licenses'
    notices.mkdir(exist_ok=True)
    for f in (root/'LICENSE',root/'THIRD_PARTY_NOTICES.md',root/'node_modules/three/LICENSE'):
        shutil.copyfile(f,notices/('Three-LICENSE' if 'three' in f.parts else f.name))
    generate(source, assets/'profiles.json')
    run(root/'node_modules/esbuild/bin/esbuild' if os.name != 'nt' else root/'node_modules/@esbuild/win32-x64/esbuild.exe','viewer.js','--bundle','--minify','--legal-comments=eof','--outfile='+str(assets/'viewer.js'))
    classes = work/'classes'
    classes.mkdir(exist_ok=True)
    run('javac','-encoding','UTF-8','--release','11','-classpath',android,'-d',classes,*Path('src').rglob('*.java'))
    run('jar','cf',work/'classes.jar','-C',classes,'.')
    run(tool('d8'),'--min-api','29','--lib',android,'--output',work,work/'classes.jar')
    run(tool('aapt2'),'compile','--dir','res','-o',work/'res.zip')
    pack = work/'package.apk'
    run(tool('aapt2'),'link','-o',pack,'--manifest','AndroidManifest.xml','-I',android,'-A',assets,work/'res.zip')
    assembled = work/'assembled.apk'
    with zipfile.ZipFile(pack) as resources, zipfile.ZipFile(assembled,'w') as out, zipfile.ZipFile(apk) as original:
        for entry in resources.infolist():
            out.writestr(entry.filename,resources.read(entry),entry.compress_type)
        out.write(work/'classes.dex','classes.dex',zipfile.ZIP_DEFLATED)
        for entry in original.namelist():
            if entry.startswith('lib/arm64-v8a/liborca') and entry.endswith('.so'):
                out.writestr(entry,original.read(entry),zipfile.ZIP_DEFLATED)
    run(tool('zipalign'),'-f','4',assembled,work/'aligned.apk')
    release = work/'CD-0.1.6.apk'
    run(tool('apksigner'),'sign','--ks',os.environ['CD_KEYSTORE'],'--ks-pass','env:CD_STORE_PASSWORD','--out',release,work/'aligned.apk')
    run(tool('apksigner'),'verify','--verbose','--print-certs',release)
if __name__ == '__main__':
    main()

