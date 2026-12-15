# Pocketop extensions

[한국어](README.ko.md)

An extension is one folder: an `extension.json` (the manifest) that says what it does, and scripts that run inside Ubuntu. It cannot contain Android code.
This page takes you from a first extension to the official list. Every manifest field is defined in the [extension spec](../docs/extension-spec.md) (Korean).

**What the app does today.** It installs, updates and removes extensions from the market. It runs `services` and `startup`, answers `pocketop-ext`, and shows widgets on the phone screen, on the desktop panel and on the desktop itself (Settings › Appearance › Widgets). Tiles go on the home screen. Settings appear on the extension's page in the market, and also in a settings group if you name one in `group`. It puts themes on and takes them off (Settings › Appearance › Themes). For `image` settings people pick one of your pictures or one from the phone’s gallery, and with `pocketop` the picture also becomes the phone screen’s background. With `desktop` it becomes the monitor’s background too (the `sky` example uses both).

## Your first extension

You need this repository, Python 3 and Linux. To install on a phone you also need either a public GitHub repository, or adb and a debug build of the app that you built yourself.

**1. Copy an example.** In [`examples/water`](examples/water) a tile and a widget share one command. It has no packages and no install script. From the top of the repository:

```bash
cp -r extensions/examples/water extensions/examples/tea
cd extensions/examples/tea
mv bin/water-example bin/tea
sed -i 's/water-example/tea/g' extension.json bin/tea
```

**2. Make it yours.** In `extension.json`, change:

- `id`: `<GitHub account>.<name>` in lower case (`alice.tea`). An id without a dot is only for the official list.
- `name`, `summary`, `description`, `author`, `license`
- the `label` and `icon` of the tile and the widget (`nf:` and a [Nerd Font](https://www.nerdfonts.com/cheat-sheet) code)

Put the full text of your license in the bundle as `LICENSE`. The official list requires it.

`bin/tea` is an ordinary executable. A widget command prints its value once and ends within 2 seconds: one line of text, or one JSON object ([format](../docs/extension-spec.md#36-위젯-widgets)). You can run it on your computer first. Only give it a state folder, as the engine would:

```bash
export POCKETOP_EXT_STATE=$(mktemp -d)
bin/tea add; bin/tea today
```

`pocketop-ext`, which asks the app for things, does not exist on your computer, so you will see "not found". It works on the phone.

**3. Check it.** Back at the top of the repository:

```bash
tools/ci/ext-manifest-check.py extensions/examples/tea
tools/rootfs/ext-engine-test.sh -k installable_examples
```

The first checks the manifest and the files. For a theme it also lists, marked "참고" (note), the colours the app would replace and the ones that are hard to see. The second installs and removes every extension in `extensions/examples/` in a throwaway Ubuntu, and fails if anything is different from before. It uses no network and replaces apt packages with empty ones, so check on a phone that the programs from your packages really run.

**4. Install it on a phone.** The phone needs Ubuntu installed in the app and a screen lock. There are two ways.

*From a GitHub repository (any build of the app).* Push the `tea` folder to a public repository. The owner's name must match the first part of `id`. On the phone, turn on Developer options in Settings › Updates and about, and enter the address in "Add an extension by repository address". The extension appears in the market's Community tab, marked as not reviewed. Install it from there.
Without a tag the app takes the last commit of the default branch, so you can push a change, enter the address again and choose Reinstall, even with the same version. With tags such as `v1.0.0` it takes the highest one.

*From a file*, with [your own debug build](../CONTRIBUTING.md#빌드):

```bash
tar -C extensions/examples -czf tea.tar.gz tea
adb push tea.tar.gz /sdcard/Download/
tools/debug/gui.sh ext 'install /sdcard/Download/tea.tar.gz' --wait 600
```

Either way, scroll the dialog on the phone to the end and allow it. The tile takes the first free place on the home screen. The widget is listed in Settings › Appearance › Widgets. With a debug build you can also run:

```bash
tools/debug/gui.sh gui 'widget try bar 5 /opt/pocketop/bin/tea today'   # try a widget command on the phone screen, installed or not; 'widget try off' takes it away
tools/debug/gui.sh gui 'extension tile alice.tea/drink'   # press a tile; 'extension' alone lists every tile and setting
tools/debug/gui.sh ext 'remove alice.tea'
```

Raise `version` before you install a changed copy from a file. The [debugging guide](../docs/DEBUGGING.md) (Korean, "확장 깔아 보기") has the other commands and says where the logs are.

## Examples

| Example | What it shows |
|---|---|
| [`water`](examples/water) | A tile changes a value and a widget shows it as a bar. JSON widget output, the state folder, notifications with a target |
| [`hello`](examples/hello) | An apt package, declared files, an install script, a startup command, a tile that opens the phone terminal, a widget whose icon spins on the desktop panel |
| [`notes`](examples/notes) | The four tile actions (in the background, in the phone terminal, on the monitor, a feature of the app) and settings. Reading a setting, `apply` |
| [`ssh`](examples/ssh) | Asking the person: a secret typed on the phone, the share sheet, data that must be kept |
| [`sky`](examples/sky) | Pictures only: pick one background for the phone screen and the monitor, or a different one for the monitor. No scripts, works without Ubuntu (phone screen only) |
| [`paper`](examples/paper) | A theme: changes the phone and the KDE desktop together and puts both back when removed. The phone part works without Ubuntu |

[`schema/examples`](schema/examples) has more manifests. Those are manifests only and cannot be installed.

## The manifest

Required: `apiVersion`, `id`, `name`, `summary`, `author`, `version`, `license`, `minAppVersion`, `platforms`, `needs`, `permissions`. Add the rest only when you use it.

| To do this | Write this |
|---|---|
| Install apt packages | [`permissions.apt`](../docs/extension-spec.md#33-권한-permissions). Do not run `apt install` in a script |
| Write files outside your own folders | [`permissions.files`](../docs/extension-spec.md#33-권한-permissions) and `install` |
| Put a tile on the home screen | [`tiles`](../docs/extension-spec.md#35-타일-tiles) |
| Let the person choose a value | [`settings`](../docs/extension-spec.md#38-설정-항목-settings). Scripts read it from `$POCKETOP_EXT_CONFIG/settings.json` |
| Change the colours and background of the phone and desktop | [`themes`](../docs/extension-spec.md#37-테마-themes) |
| Show a value | [`widgets`](../docs/extension-spec.md#36-위젯-widgets) |
| Keep a program running, or run one at start | [`services`, `startup`](../docs/extension-spec.md#39-자동-실행-services-startup) |
| Offer a command in the person's shell | [`commands`](../docs/extension-spec.md#310-스크립트명령자산데이터) |
| Ship files over 8 MiB | [`assets`](../docs/extension-spec.md#310-스크립트명령자산데이터) |
| Ask or tell the person something | [`pocketop-ext`](../docs/extension-spec.md#43-앱에-부탁하기-pocketop-ext) |

Point your editor at the [schema](schema/extension-v1.schema.json) for completion. `$schema` in the examples is a path inside this repository: when you move the folder to your own, change it to `https://github.com/gjaku1031/pocketop/raw/main/extensions/schema/extension-v1.schema.json` or delete it. The app does not read it. Commands do not go through a shell: `~` and `&&` mean nothing unless you write `["sh", "-c", "…"]`.

Avoid taking global shortcuts by default. Leave what differs from person to person, such as keys that open apps, empty and let the person pick it in the settings. Mention a shortcut you do need in the `description` ([review criterion C5](REVIEW.md#c-no-more-than-it-needs)).

## Sending notifications

From a program your extension started, one line gives a phone notification, a notice in the corner of the monitor, sound and vibration. Say what it is about in `--target`, and the person can turn off just that (Pocketop 0.5.1 and later).

```sh
#!/bin/sh
# Notifications from a nightly backup. The person can mute Photos and keep Documents
for what in Photos Documents; do
  if backup "$what"; then
    pocketop-ext notify --target "$what" --title "$what" --quiet "Backed up" || true
  else
    pocketop-ext notify --target "$what" --title "$what" "Backup failed" || true
  fi
done
```

- The person asks Claude in Ubuntu: "turn off the Photos backup notifications". Claude picks the target by its `--target` text, and the person sees that text again in the settings. Always write the same text, without numbers or times that change.
- A notification can fail: the person turned it off, or there were too many. `|| true` keeps your script going.
- The app refuses calls made directly from the person's shell or `cron`. Call it from `services`, or through a command you offer in `commands`.
- If one target sends several kinds of news, split the rows with `--tag`. The rest is in the [specification](../docs/extension-spec.md#43-앱에-부탁하기-pocketop-ext) (Korean).

The example is [`water`](examples/water): it lets the person turn off the notification for each glass and keep the one for the daily goal. Passing on notifications from another tool works the same way: your service finds where a notification came from (one pane on a server, one job) and sends it with that as the target. The app knows nothing about that tool.

## Clean removal

The engine puts back **what you declared**, so most extensions need no `uninstall`.

- Declare a file you create as `own`, a few lines added to a file that may exist as `block`, and a file you replace as `restore` ([modes](../docs/extension-spec.md#33-권한-permissions)).
- Declare a file in the home folder that is meant to stay after removal (a program the person chose to download, settings they go on editing) as `keep`. The install dialog says it "stays after removal", and the engine neither puts it back nor deletes it. It cannot be used in places that start by themselves or are [unsafe to leave behind](schema/examples/keep-never.json), such as `~/.ssh`. Say why in the `description`, and set `minAppVersion` to `0.4.0` or higher.
- Keep your own values in `$POCKETOP_EXT_CONFIG` and `$POCKETOP_EXT_STATE`. The engine deletes them when the person chooses to delete the data too.
- Declare anything else the person must not lose (generated keys, saved games) as `data`.
- Write `install` so that it can run many times. Updates and reinstalls call it again.
- Do not write the path of the install folder into a file. It changes with every version. Use `/opt/pocketop/bin/<command>` or `$POCKETOP_EXT_DIR`.

## Getting on the official list

The official list is [`index.json`](index.json) in this folder. Your extension stays in your own GitHub repository. The list holds only **the reviewed commit and the hash of its bundle**.

1. Read the [review criteria](REVIEW.md). The license must be open source.
2. Commit your extension to a public repository. The bundle is the top of the repository or a folder up to three levels down.
3. In a checkout without untracked files, get the hash: `tools/ci/ext-manifest-check.py --digest <bundle folder>`
4. Add an entry to `extensions` in `index.json`. Leave out `path` if the bundle is the top of the repository. Leave out `recommended` too: it decides what the setup guide suggests, and the reviewer sets it.

   ```json
   {
     "id": "alice.tea",
     "repository": "https://github.com/alice/pocketop-tea",
     "path": "extensions/tea",
     "version": "1.0.0",
     "commit": "<40 characters>",
     "sha256": "<the hash from step 3>"
   }
   ```

5. Commit, then run `tools/ci/ext-index.py check --base origin/main`. CI runs the same check.
6. Open a PR ([rules for commits and PRs](../CONTRIBUTING.md#커밋과-pr), Korean: sign off every commit with `git commit -s`). Say what the extension does, why it needs each permission, and what you saw on a phone. English is fine.

A new version goes the same way: a PR that changes `version`, `commit` and `sha256`. If the repository or the id changes, or several extensions become one, use `replaces` ([list fields](../docs/extension-spec.md#목록)). Give the new extension a higher version than the old ones, and make its `install` recognise what the old ones already did: the engine takes over the installed old ones and hands their files and settings to the new one ([specification 3.1 "id"](../docs/extension-spec.md#31-맨-위-항목), Korean). `starter`, which took over the Mac-style starter, top bar chips, launcher and widget pack, is the example.
