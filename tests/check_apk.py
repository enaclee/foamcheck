"""Inspect APK native libraries (ELF PT_LOAD alignment), without executing them."""
import struct
import sys
import zipfile

def aligned(data):
    if data[:4] != b'\x7fELF' or data[4] != 2 or data[5] not in (1, 2):
        raise ValueError("Expected 64-bit ELF")
    endian = '<' if data[5] == 1 else '>'
    off = struct.unpack_from(endian+'Q', data, 32)[0]
    size, count = struct.unpack_from(endian+'HH', data, 54)
    if size < 56 or count == 0 or off + size * count > len(data):
        raise ValueError("Invalid program headers")
    loads = []
    for i in range(count):
        fields = struct.unpack_from(endian+'IIQQQQQQ', data, off + i * size)
        if fields[0] == 1:
            loads.append(fields[-1] >= 16384 and fields[2] % 16384 == fields[3] % 16384)
    return bool(loads) and all(loads)

with zipfile.ZipFile(sys.argv[1]) as apk:
    bad = apk.testzip()
    if bad: raise SystemExit("Corrupt APK entry: "+bad)
    libs = [n for n in apk.namelist() if n.startswith('lib/') and n.endswith('.so')]
    abis = {n.split('/')[1] for n in libs}
    print("Native ABIs:", ', '.join(sorted(abis)))
    if 'lib/arm64-v8a/libopencv_java4.so' not in libs:
        raise SystemExit("Missing ARM64 OpenCV")
    all_ok = True
    for name in libs:
        if name.split('/')[1] not in ('arm64-v8a', 'x86_64'): continue
        ok = aligned(apk.read(name))
        print(name, "PASS" if ok else "FAIL (16 KiB alignment)")
        all_ok &= ok
    print("16 KiB ELF alignment:", "PASS" if all_ok else "FAIL; not certified for 16 KiB devices")
    if not all_ok: print("::warning::Native libraries require a 16 KiB-compatible build")
