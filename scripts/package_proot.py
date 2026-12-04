#!/usr/bin/env python3
"""Recreate the ARM64 PRoot binaries from the pinned upstream Android builds."""
import hashlib
import pathlib
import subprocess
import tempfile
import urllib.request

REPOSITORY = 'https://packages.termux.dev/apt/termux-main/pool/main/'
PACKAGES = {
    'p/proot/proot_5.1.107.104_aarch64.deb':
        'deecd14c8f2e05f2235d9edddc211ba288033091e10dbc06c0619a5af6f064db',
    'libt/libtalloc/libtalloc_2.5.0_aarch64.deb':
        '556591f43bb773ad8777e1a29522640866a55f95dab71914418b94a8c58ad5a7',
    'liba/libandroid-shmem/libandroid-shmem_0.7_aarch64.deb':
        '0da3a24d558b93c92bcf8d611e0826a99ff96e396b148e6cdf33b47c47c57ff6',
}
BINARIES = {
    'bin/proot': 'libproot.so',
    'libexec/proot/loader': 'libproot-loader.so',
    'lib/libtalloc.so.2.5.0': 'libtalloc.so',
    'lib/libandroid-shmem.so': 'libandroid-shmem.so',
}


def replace_elf_string(binary, old, new):
    old += b'\0'
    replacement = new.ljust(len(old), b'\0')
    if len(new) >= len(old) or binary.count(old) != 1:
        raise ValueError(f'Expected exactly one ELF string {old!r}')
    return binary.replace(old, replacement)


def main():
    repo = pathlib.Path(__file__).resolve().parents[1]
    target = repo / 'android/app/src/main/jniLibs/arm64-v8a'
    target.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as directory:
        temporary = pathlib.Path(directory)
        for path, checksum in PACKAGES.items():
            with urllib.request.urlopen(REPOSITORY + path, timeout=30) as connection:
                archive = connection.read()
            if hashlib.sha256(archive).hexdigest() != checksum:
                raise ValueError(f'Unexpected checksum for {path}')
            package = temporary / pathlib.Path(path).name
            package.write_bytes(archive)
            payload = subprocess.check_output(['ar', 'p', package, 'data.tar.xz'])
            subprocess.run(['tar', '-xJf', '-', '-C', directory], input=payload, check=True)

        prefix = temporary / 'data/data/com.termux/files/usr'
        for source, name in BINARIES.items():
            binary = (prefix / source).read_bytes()
            if name != 'libproot-loader.so':
                binary = replace_elf_string(binary, b'/data/data/com.termux/files/usr/lib', b'$ORIGIN')
            if name in {'libproot.so', 'libtalloc.so'}:
                binary = replace_elf_string(binary, b'libtalloc.so.2', b'libtalloc.so')
            (target / name).write_bytes(binary)


if __name__ == '__main__':
    main()
