"""Download the pinned, unmodified official Android CPython distribution."""
import hashlib
import pathlib
import shutil
import tarfile
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parents[1]
OUT = ROOT / "runtime"
URL = "https://www.python.org/ftp/python/3.15.2/python-3.15.2-aarch64-linux-android.tar.gz"
SHA = "cfd4f0fdaff465ba62ebf3c3df2c8c410d0802fef3f98897082460df704cfef6"
if OUT.exists():
    shutil.rmtree(OUT)
OUT.mkdir()
archive = OUT / "python.tar.gz"
urllib.request.urlretrieve(URL, archive)
assert hashlib.sha256(archive.read_bytes()).hexdigest() == SHA, "Runtime checksum mismatch"
with tarfile.open(archive) as tar:
    tar.extractall(OUT / "download", filter="data")
prefix = next(p.parent.parent for p in (OUT / "download").rglob("libpython3.15.so"))
lib = prefix / "lib"
native = OUT / "jniLibs" / "arm64-v8a"
native.mkdir(parents=True)
for p in lib.glob("*.so"):
    shutil.copy2(p, native / p.name)
assets = OUT / "assets" / "python"
(assets / "lib").mkdir(parents=True)
shutil.copytree(lib / "python3.15", assets / "lib" / "python3.15", symlinks=False)
shutil.copytree(prefix / "include", OUT / "include", symlinks=False)
for p in (OUT / "download").rglob("*"):
    if p.is_file() and (p.name.upper().startswith(("LICENSE", "COPYING", "NOTICE"))) and not p.is_relative_to(lib / "python3.15"):
        dest = assets / "licenses" / p.relative_to(OUT / "download")
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(p, dest)
assert (assets / "lib" / "python3.15" / "encodings").exists()
print("CPython verified and staged:", prefix)

# Pip is not supplied by ensurepip on Android. Vendor a pinned universal wheel.
import subprocess
import sys
import zipfile
wheel_dir = OUT / "wheels"
wheel_dir.mkdir()
subprocess.run([sys.executable, "-m", "pip", "download", "--only-binary=:all:", "--no-deps", "--dest", str(wheel_dir), "pip==26.3"], check=True)
wheel = next(wheel_dir.glob("pip-*.whl"))
with zipfile.ZipFile(wheel) as z:
    z.extractall(assets / "vendor")
