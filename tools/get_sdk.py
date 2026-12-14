"""Download and verify the Android 35 build prerequisites into the local project."""
from pathlib import Path
import hashlib, urllib.request, shutil, zipfile, concurrent.futures

ROOT = Path(__file__).resolve().parent.parent / ".tools"
ROOT.mkdir(exist_ok=True)
PACKAGES = [
    ("platform-35_r02.zip","0bb560a90a7a2cbd0dd8348224d518b638fe7949"),
    ("build-tools_r35_windows.zip","af059bb67cf7786f45ee0db85e2d24985df1b4b6"),
    ("platform-tools_r37.0.3-win.zip","7fea85bc18d0480bc81d3603952d666f49496e5a"),
]
def get(pair):
    name, sha = pair
    zipname = ROOT / name
    if not zipname.is_file() or hashlib.sha1(zipname.read_bytes()).hexdigest() != sha:
        with urllib.request.urlopen("https://dl.google.com/android/repository/"+name,timeout=90) as src, zipname.open('wb') as f:
            shutil.copyfileobj(src,f)
    if hashlib.sha1(zipname.read_bytes()).hexdigest() != sha:
        raise ValueError("Incorrect checksum: "+name)
    with zipfile.ZipFile(zipname) as z:
        z.extractall(ROOT)
        print(name, z.namelist()[0], flush=True)
if __name__ == "__main__":
    with concurrent.futures.ThreadPoolExecutor(3) as pool:
        list(pool.map(get,PACKAGES))
