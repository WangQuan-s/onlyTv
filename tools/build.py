"""Rebuild a signed, aligned universal Android TV APK on Windows with JDK 17."""
from pathlib import Path
import argparse, os, subprocess as sp, secrets, zipfile, shutil, hashlib
from xml.etree import ElementTree
import media_deps

ROOT=Path(__file__).resolve().parents[1]
os.chdir(ROOT)
sdk=ROOT/'.tools'
platform=sdk/'android-35'/'android.jar'
bt=next(sdk.glob('*/aapt2.exe')).parent
jdk=Path(os.environ.get("JAVA_HOME",r"C:\Program Files\Java\jdk-17"))/'bin'
def run(*args):
    sp.run([str(arg) for arg in args],check=True)
work=ROOT/'build'
work.mkdir(exist_ok=True)
# Fresh compiler directories prevent removed classes from reaching a later APK.
def build(test_network=False):
    media=media_deps.jars()
    out=work/secrets.token_hex(8)
    out.mkdir()
    classes=out/'classes'
    classes.mkdir()
    manifest=Path('app/AndroidManifest.xml')
    sources=sorted(Path('app/src').rglob('*.java'))
    if test_network:
        # Only the disposable emulator package contains the fake network signal.
        sources=[src for src in sources if src.name!='NetworkState.java']
        sources.append(Path('tests/fixtures/NetworkState.java'))
        tree=ElementTree.parse(manifest)
        name='{http://schemas.android.com/apk/res/android}versionName'
        root=tree.getroot()
        root.set(name,root.attrib[name]+'-test')
        manifest=out/'AndroidManifest.xml'
        ElementTree.register_namespace('android','http://schemas.android.com/apk/res/android')
        tree.write(manifest,encoding='utf-8',xml_declaration=True)
    run(bt/'aapt2.exe','compile','--dir','app/res','-o',out/'res.zip')
    run(bt/'aapt2.exe','link','-I',platform,'--manifest',manifest,'-A','app/assets',
        '-o', out/'raw.apk',out/'res.zip')
    run(jdk/'javac.exe','-encoding','UTF-8','--release','8','-classpath',media_deps.classpath(platform,media),
        '-d',classes,*sources)
    with zipfile.ZipFile(out/'classes.jar','w',zipfile.ZIP_DEFLATED) as jar:
        for f in sorted(classes.rglob('*.class')):jar.write(f,f.relative_to(classes))
    run(jdk/'java.exe','-cp',bt/'lib/d8.jar','com.android.tools.r8.D8','--release','--min-api','21',
        '--lib',platform,'--output',out,out/'classes.jar',*media)
    with zipfile.ZipFile(out/'raw.apk','a',zipfile.ZIP_DEFLATED) as apk:
        for dex in sorted(out.glob('classes*.dex')):
            apk.write(dex,dex.name)
        media_deps.add_notices(apk)
    run(bt/'zipalign.exe','-f','-p','4',out/'raw.apk',out/'aligned.apk')
    keys=ROOT/'local-keys'
    keys.mkdir(exist_ok=True)
    key=keys/'jiankan.p12'
    password=keys/'password.txt'
    if not key.exists():
        if password.exists():raise Exception('Signing key missing. Restore it before updating an existing install.')
        password.write_text(secrets.token_hex(32),encoding='ascii')
        run(jdk/'keytool.exe','-genkeypair','-storetype','PKCS12','-keystore',key,'-alias','jiankan',
            '-keyalg','RSA','-keysize','3072','-validity','14500','-dname','CN=onlyTv',
            '-storepass:file',password)
    version=ElementTree.parse(manifest).getroot().attrib['{http://schemas.android.com/apk/res/android}versionName']
    apkfile=(work if test_network else ROOT)/f'onlyTv-{version}.apk'
    sign=[jdk/'java.exe','-jar',bt/'lib/apksigner.jar']
    run(*sign,'sign','--ks',key,'--ks-pass','file:'+str(password),'--v4-signing-enabled','false',
        '--out', out/'signed.apk',out/'aligned.apk')
    run(*sign,'verify','--verbose','--print-certs',out/'signed.apk')
    run(bt/'zipalign.exe','-c','4',out/'signed.apk')
    shutil.copyfile(out/'signed.apk',apkfile)
    print(apkfile,apkfile.stat().st_size,hashlib.sha256(apkfile.read_bytes()).hexdigest())
if __name__ == "__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--test-network',action='store_true',help='Emulator-only connectivity fixture in build/')
    build(parser.parse_args().test_network)
