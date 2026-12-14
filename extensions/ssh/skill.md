---
name: pocketop-ssh
description: Use on this phone's Ubuntu when the user asks to add, remove, test or connect to an SSH server, to make a short command for one, to see a server's herdr panes, or to turn phone notifications for a herdr pane off or on ("turn off notifications for X", "X 알림 꺼 줘").
---
The Pocketop "Server connections" extension manages SSH servers with the `pocketop-ssh` command. It is not on PATH: call it as `/opt/pocketop/bin/pocketop-ssh`.

- `pocketop-ssh list` prints server names. `pocketop-ssh test <server>` checks the connection.
- `pocketop-ssh add <name> <address> [user] [port] [jump server]` and `pocketop-ssh remove <name>` change only the Pocketop block in `~/.ssh/config`. Leave that block to the command and edit the user's own lines by hand. A jump server is a name from the list or `user@address:port`; pass `''` for a user or port to skip.
- `pocketop-ssh alerts <server>` lists the herdr panes and the muted names. Run it first to get the exact pane name.
- `pocketop-ssh mute <server> '<pane name>'` and `pocketop-ssh unmute …` change the mute list on that server. `*` matches anything, so quote the name. It takes effect from the next notification. Use these commands for this extension rather than the general `alerts_mute` tool of the Pocketop MCP server, which mutes a pane on this phone only and does not see the list on the server. `alerts` shows both and `unmute` turns on both.
- Connecting is interactive: tell the user to type `ssh <server>`, or `/opt/pocketop/bin/pocketop-ssh connect <server>` to continue the server's herdr or tmux session.
- For a shorter command, add the user's own line to `~/.bashrc`, for example `alias dev='/opt/pocketop/bin/pocketop-ssh connect dev'`. There is no `goto` command any more; switch leftover `goto <server>` lines to this one.
- `herdr` in Ubuntu must be the extension's `/usr/local/sbin/herdr`. If `type herdr` shows `~/.local/bin/herdr` because that folder comes first on PATH, add `alias herdr=/usr/local/sbin/herdr`.
