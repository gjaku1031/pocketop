---
name: pocketop-ssh
description: Use on this phone's Ubuntu when the user asks to add, remove or test an SSH machine, to see a machine's herdr panes, or to turn phone notifications for a herdr pane off or on ("turn off notifications for X", "X 알림 꺼 줘").
---
The Pocketop SSH extension manages machines with the `pocketop-ssh` command.

- `pocketop-ssh list` prints machine names. `pocketop-ssh test <machine>` checks the connection.
- `pocketop-ssh add <name> <address> [user] [port]` and `pocketop-ssh remove <name>` change only the Pocketop block in `~/.ssh/config`. Leave that block to the command and edit the user's own lines by hand.
- `pocketop-ssh alerts <machine>` lists the herdr panes and the muted names. Run it first to get the exact pane name.
- `pocketop-ssh mute <machine> '<pane name>'` and `pocketop-ssh unmute …` change the mute list on that machine. `*` matches anything, so quote the name. It takes effect from the next notification.
- Connecting (typing a machine's name in a shell) is interactive: tell the user to type it.
