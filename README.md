# Pocketop

[한국어](README.ko.md)

Plug a monitor into your Android phone and work on it like a computer: an Ubuntu desktop (KDE Plasma) on the monitor, and the phone becomes the control deck.

**Work in progress.** There is no public release yet. Screenshots and the list of tested phones will be added before the first one.

## What it does

- **Desktop on the monitor.** Ubuntu runs inside the app, without root and without proot, with GPU acceleration on Adreno phones.
- **The phone is the control deck.** Tiles, a phone terminal, camera, microphone and sound controls.
- **High refresh rate.** Some phones lock external monitors to 60 Hz. Pocketop can get 120 Hz or more on the ones where a way is known.
- **Game streaming** from a Windows PC running Apollo (Moonlight compatible).
- **MCP server in the app**, so an assistant in the Ubuntu guest can change settings and read logs. Risky actions need your approval on the phone.
- **Extensions and a market.** Pick features that run inside Ubuntu, then install, update and remove them. [How to make one](extensions/README.md).

What comes next is in the [product requirements](docs/PRD.md) (Korean).

## Away from home

For ssh or game streaming, the phone and your computer have to reach each other. Away from home, put both on the same network with a VPN app. For example, install [Tailscale](https://tailscale.com/download) on the phone and the computer, sign in to the same account, and connect to the address Tailscale gives you. There is nothing to turn on in Pocketop, and other VPNs work too.

## What you need

- Android 11 or later, arm64
- USB-C display output on the phone, and a monitor
- A USB-C cable that carries video: look for "video output" or "DP Alt Mode" in the product description, charging cables don't work. For an HDMI monitor, a USB-C to HDMI adapter that carries video
- A few GB of free storage for Ubuntu and the desktop
- Wireless debugging for the 120 Hz and frame pacing features

Text input supports **English and Korean only**. Other CJK input methods are not supported.

## Privacy

Pocketop sends no usage statistics. Automatic crash reports are planned; they will be sent only if you agree.

## Building and contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) (Korean). Report security problems as described in [SECURITY.md](SECURITY.md).

| Document (Korean) | What is in it |
|---|---|
| [docs/PRD.md](docs/PRD.md) | What we are building and why |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | How the code is split and how frames, input and sound flow |
| [docs/adr/](docs/adr/README.md) | Design decisions |
| [docs/FINDINGS.md](docs/FINDINGS.md) | Device problems we hit, and their causes |
| [docs/DEBUGGING.md](docs/DEBUGGING.md) | Logs, debug commands, measuring stutter and latency |
| [GLOSSARY.md](GLOSSARY.md) | Terms |

`#123` in code comments refers to an issue in the previous private repository, not here. `ADR-…` and `F-…` are in `docs/adr/` and `docs/FINDINGS.md`; missing numbers were not carried over.

## License

Pocketop is licensed under the [GNU General Public License v3.0](LICENSE). Contributions need a sign-off (`git commit -s`, [DCO](https://developercertificate.org/)).

## Muting alerts from some herdr panes

This works with the “SSH machines” extension, and in Ubuntu homes that an earlier version set up for [herdr](https://github.com/herdrdev/herdr). With the extension, `pocketop-ssh mute <machine> '<pane name>'` edits the list for you.

On the machine where herdr runs, put pane names in `~/.config/deck/alert-mute`, one per line. `*` matches anything and `#` starts a comment line. The phone then neither vibrates nor notifies for those panes, from the next alert on:

```sh
mkdir -p ~/.config/deck && echo 'worker-*' >> ~/.config/deck/alert-mute
```

Claude Code in the guest can edit the same file through Pocketop's MCP tools: `alerts_list`, `alerts_mute`, `alerts_unmute`.

## Where the code comes from

Third-party code in this repository. Every file and asset, with versions and open questions, is listed in [docs/third-party.md](docs/third-party.md) (Korean); notices are in [NOTICE](NOTICE). Files we changed say so at the top.

| Path | From | License |
|---|---|---|
| `android/app/src/main/cpp/waylandcomp/`, `android/app/src/main/cpp/shaders/`, `android/app/src/main/java/com/droiddeck/` | [DroidDeck](https://github.com/Droid-Deck/DroidDeck), modified | GPL-3.0. The shaders include code from AMD, NVIDIA (MIT) and Qualcomm (BSD-3-Clause), see `THIRD_PARTY_NOTICES.txt` in the folder |
| `android/app/src/main/cpp/adrenotools/` | libadrenotools and linkernsbypass, via DroidDeck | BSD-2-Clause (`LICENSE` files in the folder) |
| `android/app/src/main/jniLibs/`, `android/app/src/main/assets/graphics_driver/` | prebuilt libwayland-server, libffi and Turnip (Mesa), via DroidDeck | MIT (texts in [licenses/](licenses/)) |
| `guest/libdeckgpu/drm.c`, `guest/rootfs/etc/droiddeck/`, `guest/rootfs/usr/local/bin/sudo` and `pkexec`; `guest/assets/linux/deck-desktop.sh` is based on its desktop scripts | DroidDeck | GPL-3.0 |
| `tools/hook-build/patches/` (applied to DroidDeck `tools/nativeguest`, which is fetched at build time and shipped in the APK) | DroidDeck | Apache-2.0 |
| `android/moonlight/` | Artemis and moonlight-common-c, with enet, nanors, OpenSSL 3.5 (built from source) and opus | GPL-3.0; MIT, MIT, Apache-2.0, BSD. See [UPSTREAM.md](android/moonlight/UPSTREAM.md) |
| `android/third_party/ghostty-vt/` | [Ghostty](https://github.com/ghostty-org/ghostty) libghostty-vt | MIT. See [UPSTREAM.md](android/third_party/ghostty-vt/UPSTREAM.md) |
| `android/app/src/main/cpp/deckvt.cpp` (snapshot format and key mapping) | [expo-libghostty](https://github.com/arcboxlabs/expo-libghostty) | MIT |
| `guest/rootfs/usr/share/plasma/desktoptheme/deck/`, `extensions/starter-mac/theme/` | KDE Breeze, modified | LGPL |
| `android/app/src/main/assets/fonts/` | OpenMono Nerd, D2Coding, Pretendard, Noto Sans Symbols | OFL-1.1, icons in OpenMono Nerd under several licenses (`OFL-*` and `LICENSE-*` files in the folder) |

The app also packs OkHttp, Okio, Kotlin, AndroidX Annotation (Apache-2.0), Bouncy Castle (MIT-style) and JCodec (BSD-2-Clause).

Downloaded by the phone during setup, not part of the APK: Ubuntu base (Canonical), the DroidDeck desktop pack with its Mesa build (Droid-Deck/DroidDeck-Components), and DD-Turnip (Droid-Deck/Drivers). URLs and checksums are in `GuestManifest.java` and `guest/rootfs/usr/local/sbin/deck-desktop-install`.

Pocketop is not affiliated with any of these projects.
