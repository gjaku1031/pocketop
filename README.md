# Pocketop

Phone + external monitor = a working computer (Android). Work in progress, private.

- Product requirements (Korean): [docs/PRD.md](docs/PRD.md)
- For contributors and agents: [AGENTS.md](AGENTS.md)

Pocketop is licensed under the [GNU General Public License v3.0](LICENSE). Contributions need a sign-off (`git commit -s`, [DCO](https://developercertificate.org/)).

`#123`, `ADR-…` and `F-…` in code comments refer to the previous private repository, not to issues here.

## Where the code comes from

Third-party code in this repository. Every file and asset, with versions and open questions, is listed in [docs/third-party.md](docs/third-party.md) (Korean); notices are in [NOTICE](NOTICE). Files we changed say so at the top.

| Path | From | License |
|---|---|---|
| `android/app/src/main/cpp/waylandcomp/`, `android/app/src/main/cpp/shaders/`, `android/app/src/main/java/com/droiddeck/` | [DroidDeck](https://github.com/Droid-Deck/DroidDeck), modified | GPL-3.0. The shaders include code from AMD, NVIDIA (MIT) and Qualcomm (BSD-3-Clause), see `THIRD_PARTY_NOTICES.txt` in the folder |
| `android/app/src/main/cpp/adrenotools/` | libadrenotools and linkernsbypass, via DroidDeck | BSD-2-Clause (`LICENSE` files in the folder) |
| `android/app/src/main/jniLibs/`, `android/app/src/main/assets/graphics_driver/` | prebuilt libwayland-server, libffi and Turnip (Mesa), via DroidDeck | MIT (texts in [licenses/](licenses/)) |
| `guest/libdeckgpu/drm.c`, `guest/rootfs/etc/droiddeck/`, `guest/rootfs/usr/local/bin/sudo` and `pkexec`; `guest/assets/linux/deck-desktop.sh` is based on its desktop scripts | DroidDeck | GPL-3.0 |
| `tools/hook-build/patches/` (applied to DroidDeck `tools/nativeguest`, which is fetched at build time and shipped in the APK) | DroidDeck | Apache-2.0 |
| `android/moonlight/` | Artemis and moonlight-common-c, with enet, nanors, OpenSSL 1.1.1 and opus | GPL-3.0; MIT, MIT, OpenSSL/SSLeay, BSD. See [UPSTREAM.md](android/moonlight/UPSTREAM.md) |
| `android/third_party/ghostty-vt/` | [Ghostty](https://github.com/ghostty-org/ghostty) libghostty-vt | MIT. See [UPSTREAM.md](android/third_party/ghostty-vt/UPSTREAM.md) |
| `android/app/src/main/cpp/deckvt.cpp` (snapshot format and key mapping) | [expo-libghostty](https://github.com/arcboxlabs/expo-libghostty) | MIT |
| `guest/rootfs/usr/share/plasma/desktoptheme/deck/` | KDE Breeze, modified | LGPL |
| `android/app/src/main/assets/fonts/` | OpenMono Nerd, D2Coding, Pretendard, Noto Sans Symbols | OFL-1.1, icons in OpenMono Nerd under several licenses (`OFL-*` and `LICENSE-*` files in the folder) |

The app also packs OkHttp, Okio, Kotlin, AndroidX Annotation (Apache-2.0), Bouncy Castle (MIT-style) and JCodec (BSD-2-Clause).

Downloaded by the phone during setup, not part of the APK: Ubuntu base (Canonical), the DroidDeck desktop pack with its Mesa build (Droid-Deck/DroidDeck-Components), and DD-Turnip (Droid-Deck/Drivers). URLs and checksums are in `GuestManifest.java` and `guest/rootfs/usr/local/sbin/deck-desktop-install`.

Pocketop is not affiliated with any of these projects.
