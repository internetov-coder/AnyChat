# Embedded ARM64 PRoot

The Android app packages the executables and runtime libraries below. It launches PRoot directly from the app's extracted native-library directory. The app downloads Alpine's arm64 minirootfs at installation time.

| Binary | Upstream source | License |
| --- | --- | --- |
| `libproot.so`, `libproot-loader.so` | [PRoot 5.1.107.104](https://github.com/termux/proot/tree/v5.1.107.104) | [GPL notice and license](https://github.com/termux/proot/blob/v5.1.107.104/COPYING) |
| `libtalloc.so` | [talloc 2.5.0 source archive](https://www.samba.org/ftp/talloc/talloc-2.5.0.tar.gz) | See the license files in the source archive |
| `libandroid-shmem.so` | [libandroid-shmem 0.7](https://github.com/termux/libandroid-shmem/tree/v0.7) | See the license file in the source archive |

[Upstream Android packaging recipes](https://github.com/termux/termux-packages/tree/db2fe1d0b7ab2678496502de144a9bed7c628f5c/packages) are in the `proot`, `libtalloc`, and `libandroid-shmem` directories. Run `python3 scripts/package_proot.py` to reproduce the copy of those ARM64 packages used by AnyChat. The script checks the package digests and adjusts the ELF library search path and talloc name so the binaries resolve dependencies from the APK.
