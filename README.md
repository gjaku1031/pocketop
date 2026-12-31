# Pocketop

[한국어](README.ko.md)

Plug a monitor into your Android phone and work on it like a computer: an Ubuntu desktop (KDE Plasma) on the monitor, and the phone becomes the control panel.

<!-- To add: a photo of the monitor with the desktop and the phone in one shot, a photo of the home screen, a video (plug in, the desktop appears, send the keyboard to the monitor) -->

**Early days.** It is made by one person and tested on two phones. Expect rough edges, and keep backups of anything you care about.

## Does it work on my phone?

You need **Android 11 or later, arm64, and USB-C display output**. The app installs on other phones too and hides what they can't do.

| Phone | Android | Desktop on the monitor | Graphics acceleration | High refresh rate |
|---|---|---|---|---|
| Galaxy S24 Ultra | 17 | Works | Works (Adreno) | Works, 120 Hz |
| Galaxy Note20 Ultra (Snapdragon) | 13 | Works | Works (Adreno 650) | Not available |
| Other phones with a Snapdragon (Adreno) chip | 11+ | Should work, not tested | Should work, not tested | Depends on the phone |
| Phones with another GPU (Exynos, Tensor, MediaTek) | 11+ | Not tested | Not tested | Depends on the phone |

Tried another phone? Please send a [device report](https://github.com/gjaku1031/pocketop/issues/new?template=device.yml), whether it worked or not.

## What you need

- A monitor and a USB-C cable that carries video. Look for "video output" or "DP Alt Mode" in the product description; charging cables don't work. For an HDMI monitor, use a USB-C to HDMI adapter that carries video.
- About 6 GB of free storage. Setup downloads about 1.6 GB (Ubuntu, then the desktop with Wine), so use Wi-Fi.
- **The program limit lifted.** Otherwise Android closes the desktop's programs, so the desktop can't be installed. On Android 14 and later, turn on "Disable child process restrictions" in Developer options (recommended). On Android 13 and earlier, or on phones where the app can't read that switch, pair **wireless debugging** (another switch in Developer options) instead. Wireless debugging also powers extras such as high refresh rates. The phone terminal and game streaming work without either.
- A keyboard and a mouse, Bluetooth or USB. The phone does not replace them.

Text input supports **English and Korean only**. Other CJK input methods are not supported.

## Install

1. On the phone, open [Releases](https://github.com/gjaku1031/pocketop/releases) and download the `.apk` file. Get it only from this repository.
2. Open the file. If Android asks, allow your browser or file app to install unknown apps. You can turn that off again afterwards.
3. Google Play Protect will probably warn you. [What it means, and what to tap](#if-play-protect-blocks-the-app).
4. Open Pocketop and follow the setup guide. It installs Ubuntu, lifts the program limit with you (on Android 14 and later the Developer options switch comes first, then wireless debugging), and installs the desktop.
5. Plug in the monitor and tap the **Ubuntu desktop** tile. If Samsung DeX starts instead, turn off its auto start (on newer One UI, choose mirroring instead of Extended); the guide shows where.

### If Play Protect blocks the app

Pocketop runs Ubuntu programs directly inside the app. Rules introduced in Android 10 prevent that, so Pocketop deliberately targets Android 9. Play Protect therefore says that the app was built for an older version of Android. This means some of the latest privacy protections do not apply, so read the warning and decide whether to install.

If you want to go on, tap **More details**, then **Install anyway** at the bottom. The large button cancels the installation.

<img src="docs/images/play-protect-1.ko.png" width="230" alt="The Play Protect warning on a Korean phone, with the More details line closed"> <img src="docs/images/play-protect-2.ko.png" width="230" alt="The same warning opened, with Install anyway above the large button">

(The pictures are from a phone set to Korean. The wording varies by device.)

You can leave Play Protect on. If the warning calls the app harmful or gives another reason, do not install it, and [open an issue](https://github.com/gjaku1031/pocketop/issues/new/choose).

### From 2027: Android's developer verification

During 2027 Android will start checking, on every way of installing apps, whether the developer has registered with Google. **Pocketop is not registered yet.** If that is still so when the check reaches your phone, both installing and updating Pocketop will need Android's one-time setting for apps from unverified developers:

1. Turn on Developer options in the phone's settings.
2. Confirm in the setting that nobody is pressuring you into this.
3. Restart the phone and sign in again.
4. Wait one day, then confirm with your fingerprint, face or PIN.
5. Choose 7 days or no time limit. Android still shows a warning when you install, with **Install anyway**.

The wait exists to protect people from scammers who rush them. If someone is telling you to do this right now, stop. Google describes the steps in its [FAQ](https://developer.android.com/developer-verification/guides/faq). If Pocketop gets registered, you won't need any of this, and this section will say so.

## What the app does

Pocketop does four things: the desktop (with Wine), notifications, the phone screen, and the command line that reaches them. Everything else is yours to do in Ubuntu (next section).

- **Desktop on the monitor.** Ubuntu runs inside the app, without root and without proot, with GPU acceleration on Adreno phones. `apt` works.
- **Windows programs.** Wine is part of the desktop and is set up with it. Every Windows program goes into one folder, `~/.wine`, and its shortcuts appear in the KDE menu. x86 programs are translated, so they are slower than on a PC, and some don't work yet ([how to install one](docs/UBUNTU.md#wine-으로-windows-프로그램-깔기), Korean).
- **The phone is the control panel.** Tiles, a phone terminal, camera, microphone and sound controls, and the place where you allow or refuse risky actions. One key sends the keyboard and mouse to the monitor or to the phone.
- **High refresh rate.** Some phones lock external monitors to 60 Hz. Pocketop can get 120 Hz or more on the ones where a way is known.
- **The phone as a second screen.** Drag windows from the desktop onto the phone, and move the mouse across.
- **Phone screen off.** Turn off only the phone's screen while you work on the monitor. Phones where the app isn't sure it can turn the screen back on are dimmed instead.
- **Phone files in Ubuntu** (off by default). Open the phone's downloads, photos and documents as `/sdcard`. While it is on, every program in Ubuntu can read and delete them.
- **AppImage files** open with a double click (arm64 only), and can be added to the KDE menu ([how](docs/UBUNTU.md#appimage-열기), Korean).
- **Hardware video decoding in Ubuntu** (off by default, Galaxy S24 Ultra only for now). Programs such as Chrome play video with the phone's decoder ([details](docs/UBUNTU.md#영상-해독), Korean).
- **Game streaming** from a Windows PC running Apollo (Moonlight compatible).
- **One command line, `pocketop`**, so you, a script or any assistant in the Ubuntu guest can do what the phone screen does: change settings, read logs, open the desktop. `pocketop help` lists everything ([commands](docs/COMMANDS.md), Korean). Each command has a grade: some always work, some need Developer options in Pocketop, and risky ones need your approval on the phone (fingerprint or screen lock). A few things, such as turning on wireless debugging, can only be done on the phone screen.
- **From another computer.** `pocketop remote open <Host>` opens a tunnel over ssh so a server can call the same commands, with the same grades and a shorter allow list. A notification stays on the phone while it is open ([remote tunnel](docs/REMOTE.md), Korean).

<!-- To add: the desktop with a few windows, an approval dialog, the phone terminal -->

What comes next is in the [product requirements](docs/PRD.md) (Korean).

## What you do in Ubuntu

Pocketop takes care of the desktop, Wine, notifications and the phone screen. Programs such as a browser, and how the desktop looks, are up to you in Ubuntu, with `apt` and the KDE settings. Ubuntu runs as root, so some programs need extra steps (such as Chrome and `--no-sandbox`): see [what you do yourself in Ubuntu](docs/UBUNTU.md) (Korean).

There is no market, no extensions and no MCP server since 0.6.0. Programs and settings that an installed extension put in Ubuntu stay there, and the app doesn't remove them. The app only cleans up the extension engine files it put there itself, and only those nobody changed.

## Updates

Pocketop checks this repository's releases every hour and asks before it installs anything. Android then shows its own install prompt. Installing restarts Pocketop, so programs open on the monitor close. Your Ubuntu and your files stay.

In **Settings › Updates and about** you can check right away and pick the channel: **Stable**, or **Dev** for every change as it is made. No account or token is needed.

Update from inside the app, or over the old version. Uninstalling Pocketop deletes Ubuntu and everything in it. Make a backup first in **Settings › Ubuntu**.

## Away from home

For ssh or game streaming, the phone and your computer have to reach each other. Away from home, put both on the same network with a VPN app. For example, install [Tailscale](https://tailscale.com/download) on the phone and the computer, sign in to the same account, and connect to the address Tailscale gives you. There is nothing to turn on in Pocketop, and other VPNs work too.

## Privacy

Pocketop sends no usage statistics and no crash reports. When the app crashes, it keeps the details on the phone, and they leave only in a problem report you save or share yourself.

- **What it connects to by itself:** GitHub, for updates and parts of the desktop, and the package servers of Ubuntu. They see your IP address, as with any download.
- **Camera and microphone** turn on only while a program in Ubuntu uses them, and go only to that program.
- **Programs you install in Ubuntu** follow their own rules.

## Report a problem

Open **Settings › Updates and about › Report a problem**. It collects what helps explain the problem, hides passwords, addresses and names, and shows you everything. Nothing leaves the phone until you save or share it. Read it, then attach it to a [bug report](https://github.com/gjaku1031/pocketop/issues/new?template=bug.yml). Issues are public. English and Korean are both fine.

Report security problems privately, as described in [SECURITY.md](SECURITY.md).

## Building and contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) (Korean).

| Document (Korean) | What is in it |
|---|---|
| [docs/PRD.md](docs/PRD.md) | What we are building and why |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | How the code is split and how frames, input and sound flow |
| [docs/adr/](docs/adr/README.md) | Design decisions |
| [docs/FINDINGS.md](docs/FINDINGS.md) | Device problems we hit, and their causes |
| [docs/FEATURES.md](docs/FEATURES.md) | Every feature, where it is on screen and which command does it |
| [docs/DEBUGGING.md](docs/DEBUGGING.md) | Logs, debug commands, measuring stutter and latency |
| [GLOSSARY.md](GLOSSARY.md) | Terms |

`#123` in code comments refers to an issue in the previous private repository, not here. `ADR-…` and `F-…` are in `docs/adr/` and `docs/FINDINGS.md`; missing numbers were not carried over.

## License

Pocketop is licensed under the [GNU General Public License v3.0](LICENSE). Contributions need a sign-off (`git commit -s`, [DCO](https://developercertificate.org/)).

## Where the code comes from

Third-party code in this repository. Every file and asset, with versions and open questions, is listed in [docs/third-party.md](docs/third-party.md) (Korean); notices are in [NOTICE](NOTICE). Files we changed say so at the top.

| Path | From | License |
|---|---|---|
| `android/app/src/main/cpp/waylandcomp/`, `android/app/src/main/cpp/shaders/`, `android/app/src/hook/java/com/droiddeck/` | [DroidDeck](https://gitlab.com/droiddeck/DroidDeck), modified | GPL-3.0. The shaders include code from AMD, NVIDIA (MIT) and Qualcomm (BSD-3-Clause), see `THIRD_PARTY_NOTICES.txt` in the folder |
| `android/app/src/main/cpp/adrenotools/` | libadrenotools and linkernsbypass, via DroidDeck | BSD-2-Clause (`LICENSE` files in the folder) |
| `android/app/src/hook/jniLibs/`, `android/app/src/hook/assets/graphics_driver/` | prebuilt libwayland-server, libffi and Turnip (Mesa), via DroidDeck | MIT (texts in [licenses/](licenses/)) |
| `guest/libpocketopgpu/drm.c`, `guest/rootfs/etc/droiddeck/`, `guest/rootfs/usr/local/bin/sudo` and `pkexec`; `guest/assets/linux/pocketop-desktop.sh` is based on its desktop scripts | DroidDeck | GPL-3.0 |
| `tools/hook-build/patches/` (applied to DroidDeck `tools/nativeguest`, which is fetched at build time and shipped in the APK) | DroidDeck | Apache-2.0 |
| `android/moonlight/` | Artemis and moonlight-common-c, with enet, nanors, OpenSSL 3.5 (built from source) and opus | GPL-3.0; MIT, MIT, Apache-2.0, BSD. See [UPSTREAM.md](android/moonlight/UPSTREAM.md) |
| `android/third_party/ghostty-vt/` | [Ghostty](https://github.com/ghostty-org/ghostty) libghostty-vt | MIT. See [UPSTREAM.md](android/third_party/ghostty-vt/UPSTREAM.md) |
| `android/app/src/main/cpp/pocketopvt.cpp` (snapshot format and key mapping) | [expo-libghostty](https://github.com/arcboxlabs/expo-libghostty) | MIT |
| `android/app/src/main/assets/fonts/` | OpenMono Nerd, D2Coding, Pretendard, Noto Sans Symbols | OFL-1.1, icons in OpenMono Nerd under several licenses (`OFL-*` and `LICENSE-*` files in the folder) |

The app also packs OkHttp, Okio, Kotlin, AndroidX Annotation (Apache-2.0), Bouncy Castle (MIT-style) and JCodec (BSD-2-Clause).

Downloaded by the phone during setup, not part of the APK: Ubuntu base (Canonical), the DroidDeck desktop pack with its Mesa build ([droiddeck/DroidDeck-Components](https://gitlab.com/droiddeck/DroidDeck-Components)), and DD-Turnip ([droiddeck/Drivers](https://gitlab.com/droiddeck/Drivers)). URLs and checksums are in `GuestManifest.java`.

Pocketop is not affiliated with DroidDeck or any of these projects, nor with Canonical, KDE, Google, Samsung, Anthropic or other companies named here. Their names belong to them. Thank you to everyone who made the parts it stands on.
