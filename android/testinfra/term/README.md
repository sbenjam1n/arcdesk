# Terminal recordings

Conformance data for ArcDesk's terminal emulator (`dev.arcdesk.core.term`, execution plan 4.6). A Debian image with tmux 3.3a, vim 9.0, htop 3.2 and vttest 2.7 runs each scenario in `record.py` inside a tmux pane:

- the pane waits for Enter, so `pipe-pane` records the program's output from its first byte;
- at each checkpoint the recorder waits until the program has written nothing for 0.7 s (htop is stopped with SIGSTOP first), then saves `capture-pane -p` and `-e`, the cursor and the byte offset;
- the results go to `testdata/term` (see `testdata/README.md`).

```sh
android/testinfra/term/record.sh                 # all scenarios; or name some: bash vim htop tmux vttest
```

tmux is the reference because its screen can be read back exactly. It agrees with xterm on everything vim, htop, bash and tmux itself use. It differs on three edge cases vttest probes, where ArcDesk follows xterm:

| | xterm, VTE, ArcDesk | tmux 3.3a |
|---|---|---|
| BS or CUB while a wrap is pending at the last column | moves to the column before the last | stays on the last column |
| DECSTBM with origin mode on | homes to the top of the new region | homes to the top of the screen |
| DEC line drawing in `capture-pane` | (n/a) | ASCII letters (`-p`), or between SO and SI (`-e`) |

Two tmux quirks the test allows for: `capture-pane -e` writes overline (SGR 53) as `5:3`, and the server crashes on start with `window-size manual` in its config.

`gen-char-width.py` writes the emulator's character-width table from glibc's own `wcwidth` in the same image, so the emulator lays out wide and combining characters as the programs on the server expect.
