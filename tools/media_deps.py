"""Pinned Java dependencies for onlyTv's Media3 HLS player (Android 21+).

The custom SDK build uses only HLS playback, without the UI, offline download
notifications or effects modules. The only Media3 reference to AndroidX Core
is from DownloadNotificationHelper, which the player never loads. Do not use
that helper without linking Core and merging both AARs' resources first.
"""
from concurrent.futures import ThreadPoolExecutor
from hashlib import sha256
from os import pathsep
from pathlib import Path
from tempfile import NamedTemporaryFile
from urllib.request import urlopen
from zipfile import ZipFile

CACHE = Path(__file__).resolve().parents[1] / '.tools' / 'media3'
GOOGLE = 'https://dl.google.com/dl/android/maven2/'
CENTRAL = 'https://repo.maven.apache.org/maven2/'

# SHA-256 of the original archives from Google Maven and Maven Central.
KOTLIN = 'org.jetbrains.kotlin:kotlin-stdlib:1.8.22:jar'
PACKAGES = {
    KOTLIN: '03a5c3965cc37051128e64e46748e394b6bd4c97fa81c6de6fc72bfd44e3421b',
    'androidx.media3:media3-common:1.5.1:aar': 'ee69fc48b9ea9c5e1381cbf89bcab96e254fd7bd1f31891642bb4e1c1f6c6fd7',
    'androidx.media3:media3-container:1.5.1:aar': 'b163c43acbb47244b3ffedc5f216f349cfc8ca9585d3b73b7f32b7228fd63dff',
    'androidx.media3:media3-database:1.5.1:aar': '13bf4ccce6bc9e8ef8e04a62e90fa6c1589b89bee8633f0db9f61ae2c23f6ef6',
    'androidx.media3:media3-datasource:1.5.1:aar': 'b86cfb137a94bf471d6b2802415edd4fe66038dab6986682133786ca7dd43de2',
    'androidx.media3:media3-decoder:1.5.1:aar': '6cd78cad4c1ef8aa16876fcd923eefc3894b538960798698a891cc7f419b8b34',
    'androidx.media3:media3-exoplayer:1.5.1:aar': '11bb9687acd2c0bdd0a99a32006c8ac632ac138ffd996ae7293f375514721b51',
    'androidx.media3:media3-exoplayer-hls:1.5.1:aar': '8c3ebcc8f7b285aade63cdd61721256db6f392e97d09c6c613196f8885c8bc0d',
    'androidx.media3:media3-extractor:1.5.1:aar': 'f2a146209e040409ed2cea3daa74932011c3b4ac451427f1738569821b21d084',
    'androidx.annotation:annotation-jvm:1.6.0:jar': '60b10b5ef5769b79570172e015b8159405c92f034ba88b9391a977589c9deb4e',
    'androidx.annotation:annotation-experimental:1.4.1:aar': '6bd4c7c7476f8260cd3bdbb81183583e93fc9f790c27dea7dc314181cbf87aa0',
    'androidx.collection:collection:1.2.0:jar': '16d77e8c443fa55fe9a6074d00445d520ca5c9f913cefdbf4828356255214e42',
    'androidx.exifinterface:exifinterface:1.3.6:aar': '1804105e9e05fdd8f760413bad5de498c381aa329f4f9d94c851bc891ac654c6',
    'com.google.guava:guava:33.3.1-android:jar': '2c3e41d1b380f2044d257947a3aa82dabf3ae4b978622745254aa18b6cf89ab0',
    'com.google.guava:failureaccess:1.0.2:jar': '8a8f81cf9b359e3f6dfa691a1e776985c061ef2f223c9b2c80753e1b458e8064',
}


def _write(path, content):
    with NamedTemporaryFile(dir=CACHE, delete=False) as tmp:
        tmp.write(content)
    Path(tmp.name).replace(path)


def _download(url, digest):
    archive = CACHE / url.rsplit('/', 1)[-1]
    if not archive.is_file() or sha256(archive.read_bytes()).hexdigest() != digest:
        with urlopen(url, timeout=60) as response:
            data = response.read()
        if sha256(data).hexdigest() != digest:
            raise ValueError(f'Incorrect SHA-256 for {archive.name}')
        _write(archive, data)
    return archive


def _jar(coord):
    group, module, version, packaging = coord.split(':')
    filename = f'{module}-{version}.{packaging}'
    repo = GOOGLE if group.startswith('androidx.') else CENTRAL
    url = f"{repo}{group.replace('.', '/')}/{module}/{version}/{filename}"
    archive = _download(url, PACKAGES[coord])
    if packaging == 'jar':
        return archive
    jar = archive.with_suffix('.jar')
    with ZipFile(archive) as aar:
        classes = aar.read('classes.jar')
    if not jar.is_file() or jar.read_bytes() != classes:
        _write(jar, classes)
    return jar


def jars():
    """Return the verified runtime JARs, in stable order, for javac and D8."""
    CACHE.mkdir(parents=True, exist_ok=True)
    with ThreadPoolExecutor(max_workers=5) as pool:
        return list(pool.map(_jar, (c for c in PACKAGES if c != KOTLIN)))


def classpath(platform, media):
    """Kotlin is needed for javac to read annotation metadata, not to play HLS."""
    return pathsep.join(map(str, (platform, *media, _jar(KOTLIN))))


def _license():
    return _download('https://www.apache.org/licenses/LICENSE-2.0.txt',
                     'cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30')


def add_notices(apk):
    """Bundle the licence and component versions alongside the DEX."""
    names = '\n'.join(c.rsplit(':', 1)[0] for c in PACKAGES if c != KOTLIN)
    notice = ('AndroidX libraries from the Android Open Source Project\n'
              'Guava and failureaccess from Google\n'
              'Distributed under the Apache License, Version 2.0\n\n' + names + '\n')
    apk.writestr('assets/THIRD_PARTY_NOTICES.txt', notice)
    apk.writestr('assets/LICENSE-2.0.txt', _license().read_bytes())


if __name__ == '__main__':
    for path in [*jars(), _jar(KOTLIN), _license()]:
        print(path.name)
