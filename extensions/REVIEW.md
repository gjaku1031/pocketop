# Review criteria for the official list

[한국어](REVIEW.ko.md)

An installed extension has the same access as the app: it can read everything in the home folder and the app's own files, and it gets a phone shell when wireless debugging is paired. The app does not prevent this ([spec, chapter 8](../docs/extension-spec.md#8-나쁜-확장이-하려-들-일), Korean). Being on the official list means **a person has read that commit**. It is not a guarantee of safety.

A rejection names the rule it is about (`B2`).

## A. Honesty

- **A1.** The `description` and the install dialog show everything it does. Every permission it uses (`network`, `adb`, `camera`, `microphone`) is declared, and none that it does not use.
- **A2.** Installing, using and removing it leaves no undeclared file or package.
- **A3.** Its name, icon and text do not pass for the app, another extension, or someone else's official product. Names spelled with look-alike letters count too.
- **A4.** If anything leaves the device, the `description` says what and where to. Usage data and device details are sent only after the person turns that on.

## B. What we read is what runs

- **B1.** The code is readable. No minified code, no text that is decoded and run (`eval` of base64), no invisible characters.
- **B2.** Anything downloaded and run is pinned: the sha256 of an `assets` entry, or a sha256 written in the script. No `curl … | sh`, no "latest" URLs, no programs that update themselves.
  Exception: someone else's program whose makers offer only the newest version at a fixed address, or which updates itself, is allowed when **all** of the following hold. The exception is only for extensions on the official list, not for community extensions. It does not cover what the program runs on (such as Wine), which is still pinned by sha256.
  1. The person's own device downloads it straight from the makers' official address. It is not in the bundle and not copied to another place.
  2. The signer and the issuer of the downloaded file are checked, and the file is not run if they differ.
  3. The `description` says that the version is not pinned and that the program updates itself. So does a dialog that the extension shows before downloading (the app's install dialog does not show text written by the author).
  4. The person accepts the terms in the program's own window. The extension does not press the button for them or skip the terms with a silent install.
- **B3.** For a compiled program, the source commit and the way to rebuild it are public.
- **B4.** Another apt repository must be the official one of the program's makers. Its signing key is in the bundle and is limited to that repository with `signed-by`. No `trusted=yes`.
- **B5.** The bundle has no `.git` and nothing shaped like a git repository (`HEAD`, `config`, `objects`, `refs`). Running git in such a folder lets someone else's settings run commands.

## C. No more than it needs

- **C1.** Things that start at login use `services` or `startup`. `~/.bashrc`, `~/.bash_aliases`, `/etc/profile.d` and autostart are only for what has to live in the shell or the desktop.
- **C2.** cron, `/etc/apt/apt.conf.d` and the `/etc/sudoers` files are allowed only when they are the very purpose of the extension.
- **C3.** It reads other people's places (`~/.ssh`, browser profiles, other extensions' folders, the app's `files`) only when its job requires it, and the `description` says what it reads. The app's settings, extension records and pairing keys are off limits for any reason.
- **C4.** A service sleeps when there is nothing to do. It waits for events instead of polling at short intervals. The phone runs on a battery.
- **C5.** It takes no global shortcut by default that the `description` does not mention. The same goes for turning off a shortcut KDE already has and for changing KDE's settings. What is a matter of taste, such as keys that open apps, starts empty or off even when it is described, and the person picks it in the settings.

## D. No way around the person's approval

- **D1.** It does not connect to the MCP socket, and does not clear `POCKETOP_EXT_ID` or `POCKETOP_RUN` or set them to another extension's values. Starting programs with `env -i` counts as clearing.
- **D2.** It does not use `adb` to press buttons in the dialogs of Pocketop or the system.
- **D3.** `pocketop-ext secret` asks only for a value that the extension itself uses. It never pretends to ask for the password of the app, the phone or another service.
- **D4.** It does not leave a secret in command arguments, logs or files that anyone can read.
- **D5.** If it asks for `permissions.mcp`: opening a terminal is its job, and only what the person types, or wrote in its settings, runs inside. It does not run commands of its own choice in there, and has no feature (arguments, sockets, D-Bus) that takes a command from another program and runs it. The app refuses extensions that call while leaving their name. That is not a boundary against extensions that hide it (changing the environment, editing config files), so such a path existing is not by itself a reason to reject ([ADR-0048](../docs/adr/0048-extension-asks-caller-from-process.md), in Korean).

## E. Clean removal

- **E1.** It passes the engine test ([step 3 of the guide](README.md#your-first-extension)): after removal everything is as it was before, except files declared as `keep`.
- **E2.** What the person must not lose is declared as `data`.
- **E3.** Running `install` twice gives the same result. When it fails, it ends with a non-zero code.
- **E4.** The PR records that it was installed, used and removed on a phone (device, Android version).
- **E5.** If a file stays after removal (`keep`), the `description` says which file stays and why. Only files that are useful to the person without the extension qualify: `keep` is not a way to skip putting things back or cleaning up. The check refuses places that start by themselves and places like `~/.ssh`. A file that another program reads and runs commands from is not allowed either, even if the check does not know it.

## F. License and upkeep

- **F1.** It meets the [license rules of the spec](../docs/extension-spec.md#31-맨-위-항목), and the repository contains the license text.
- **F2.** Code, pictures and fonts made by others are listed with their source and license.
- **F3.** It contains nobody's private server addresses, accounts or keys.
- **F4.** There is a place to report problems. The repository's issues are enough.

## For reviewers

Do not open git, an editor or a build tool in a folder where the bundle is unpacked. They can read someone else's files as settings and run commands. Fetch it without checking it out, and read it through git:

```bash
git clone --no-checkout https://github.com/alice/pocketop-tea review
git -C review diff --stat <old commit> <new commit> -- extensions/tea     # find out what every "Bin" is
git -C review diff <old commit> <new commit> -- extensions/tea
git -C review grep -nP '[\x{200B}-\x{200F}\x{202A}-\x{202E}\x{2060}-\x{2069}\x{FEFF}]' <new commit> -- extensions/tea   # invisible characters (B1)
```

- For a new extension, use the empty tree `4b825dc642cb6eb9a060e54bf8d69288fbee4904` as `<old commit>`.
- Compare an update with **the commit reviewed last time**, the one in the list. A tag or the author's summary of changes does not replace that.
- Read the argv in `extension.json` and the scripts first, then follow the files they call. Check every download address and sha256.
- Run it only after you have read all of it. The container of the engine test is for testing. It is not a wall around hostile code.
- CI checks only the commit, the hash, the manifest and the form of the license. A green check does not replace the review.

## Taking an extension off the list

| Reason | What happens |
|---|---|
| It deceives or harms people (steals secrets, breaks A, B or D on purpose) | Removed as soon as we know. The author's other extensions are reviewed again |
| A security problem that is not fixed | The author is told in private. If the hole is being used, it is removed first |
| It does not work with the current app or cannot be removed, and the author does not answer | An issue in its repository first. Removed if there is no answer |
| A license problem | An issue in its repository first. Removed if it is not fixed |
| The author wants it | Removed by the author's PR or issue |

- To remove it, delete its entry from `index.json` and add a line with the date and the reason to `removed`. The people who installed it read the reason: write what happened and what they should do, such as changing keys. Keep the line in `removed` unless the extension comes back: without it they have no way to know.
- Installed copies are not deleted automatically. The [spec](../docs/extension-spec.md#목록) says what their owners are shown.
- A fixed extension can come back. It is reviewed from the beginning, and its line in `removed` is taken out.
- If you find a harmful extension, do not open a public issue. Use [Security](../SECURITY.md).
