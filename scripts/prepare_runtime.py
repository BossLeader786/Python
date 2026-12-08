"""Stage the official, pinned Android CPython distribution for one APK ABI."""
import argparse
import hashlib
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile
import urllib.request
import zipfile

VERSION = "3.15.2"
ABI_SOURCES = {
    "arm64-v8a": ("aarch64", "cfd4f0fdaff465ba62ebf3c3df2c8c410d0802fef3f98897082460df704cfef6"),
    "x86_64": ("x86_64", "e5b46c72295e558991bbe98415ac29bc1448aca35a8e660ddfe017e20305cbf8"),
}
PIP_VERSION = "26.3"
PIP_HASH = "f3b60b20ffaadd4415ed7957212a38ac63fa4c5fa375bd0f4a797777940fad13"
ROOT = Path(__file__).resolve().parents[1]


def verify(path, expected):
    with path.open("rb") as source:
        actual = hashlib.file_digest(source, "sha256").hexdigest()
    if actual != expected:
        raise RuntimeError(f"Unexpected checksum for {path.name}: {actual}")


def prepare(abi):
    architecture, checksum = ABI_SOURCES[abi]
    output = ROOT / "runtime"
    partial = ROOT / "runtime-staging"
    if partial.exists():
        shutil.rmtree(partial)
    partial.mkdir()
    archive = partial / "python.tar.gz"
    name = f"python-{VERSION}-{architecture}-linux-android.tar.gz"
    urllib.request.urlretrieve(f"https://www.python.org/ftp/python/{VERSION}/{name}", archive)
    verify(archive, checksum)
    with tarfile.open(archive) as bundle:
        bundle.extractall(partial / "download", filter="data")
    prefix = partial / "download" / "prefix"
    lib = prefix / "lib"
    native = partial / "jniLibs" / abi
    native.mkdir(parents=True)
    for library in lib.glob("*.so"):
        shutil.copy2(library, native / library.name)
    assets = partial / "assets" / "python"
    (assets / "lib").mkdir(parents=True)
    shutil.copytree(lib / "python3.15", assets / "lib" / "python3.15",
                    ignore=shutil.ignore_patterns("__pycache__", "test", "tests"))
    shutil.copytree(prefix / "include", partial / "include")
    for source in (partial / "download").rglob("*"):
        if source.is_file() and source.name.upper().startswith(("LICENSE", "COPYING", "NOTICE")):
            destination = assets / "licenses" / source.relative_to(partial / "download")
            destination.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(source, destination)
    if not (assets / "lib" / "python3.15" / "encodings").is_dir():
        raise RuntimeError("CPython archive is missing its standard library")
    wheels = partial / "wheels"
    wheels.mkdir()
    subprocess.run([sys.executable, "-m", "pip", "download", "--require-hashes", "--only-binary=:all:",
                    "--no-deps", "--dest", str(wheels), "-r", str(write_requirements(partial))], check=True)
    wheel = next(wheels.glob("pip-*.whl"))
    verify(wheel, PIP_HASH)
    with zipfile.ZipFile(wheel) as bundle:
        bundle.extractall(assets / "vendor")
    for scratch in ("download", "wheels"):
        shutil.rmtree(partial / scratch)
    archive.unlink()
    (partial / "requirements.txt").unlink()
    if output.exists():
        shutil.rmtree(output)
    partial.rename(output)
    print(f"Staged CPython {VERSION} and pip {PIP_VERSION} for {abi}")


def write_requirements(output):
    path = output / "requirements.txt"
    path.write_text(f"pip=={PIP_VERSION} --hash=sha256:{PIP_HASH}\n")
    return path


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--abi", choices=ABI_SOURCES, default="arm64-v8a")
    prepare(parser.parse_args().abi)
