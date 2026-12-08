"""Verify an ARM64 APK's native ELF page alignment and CLI entry point."""
import struct
import sys
import zipfile


def verify(data, name, cli):
    if data[:6] != b"\x7fELF\x02\x01":
        raise ValueError(f"{name}: expected a little-endian 64-bit ELF")
    machine, = struct.unpack_from("<H", data, 18)
    entry, phoff = struct.unpack_from("<QQ", data, 24)
    size, count = struct.unpack_from("<HH", data, 54)
    if machine != 183:
        raise ValueError(f"{name}: expected ARM64, got machine ID {machine}")
    interpreter = False
    loads = 0
    for index in range(count):
        kind, _, offset, address, _, length, _, alignment = struct.unpack_from("<IIQQQQQQ", data, phoff + index * size)
        if kind == 1:
            loads += 1
            if alignment < 16384 or (address - offset) % 16384:
                raise ValueError(f"{name}: ELF segment is not 16 KiB aligned")
        if kind == 3:
            interpreter = data[offset:offset + length].rstrip(b"\0") == b"/system/bin/linker64"
    if not loads:
        raise ValueError(f"{name}: missing ELF load segments")
    if cli and (not interpreter or not entry):
        raise ValueError(f"{name}: Android Python launcher is not executable")


with zipfile.ZipFile(sys.argv[1]) as apk:
    python = "lib/arm64-v8a/libpython_exec.so"
    if python not in apk.namelist():
        raise ValueError("APK does not contain the Python launcher")
    for asset in ("vendor/pip/_internal/cli/main.py", "vendor/pip/_vendor/certifi/cacert.pem",
                  "lib/python3.15/_pyrepl/__init__.py"):
        if f"assets/python/{asset}" not in apk.namelist():
            raise ValueError(f"APK is missing required Python asset: {asset}")
    for name in apk.namelist():
        if name.endswith(".so"):
            verify(apk.read(name), name, name == python)
    print("Verified ARM64 ELF alignment, the executable launcher and required Python assets.")
