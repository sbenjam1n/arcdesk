#!/usr/bin/env python3
"""Records terminal sessions for the VT emulator's conformance tests (execution plan 4.6).

Each scenario runs a real program in a tmux pane of a fixed size. tmux copies everything the program
writes to a file (pipe-pane), and at each checkpoint, once the output has stopped, the recorder saves
what tmux shows (capture-pane: the text, and the text with its attributes as SGR sequences), the
cursor and the byte offset reached. The emulator must show the same after the same bytes.

Programs that redraw on a timer (htop) are stopped with SIGSTOP while a checkpoint is taken.
Run inside the terminal recording image:  python3 record.py OUTDIR SCENARIO...
"""
import json, os, signal, subprocess, sys, time

SOCK = "arcdesk-rec"
CONF = "/tmp/rec.conf"


def tmux(*args, check=True):
    return subprocess.run(["tmux", "-L", SOCK, *args], capture_output=True, text=True, check=check).stdout


class Recorder:
    def __init__(self, out, name, cols, rows, command, notes=""):
        self.out, self.name, self.cols, self.rows = out, name, cols, rows
        self.raw = os.path.join(out, name + ".raw")
        self.events, self.notes, self.command = [], notes, command
        with open(CONF, "w") as f:
            f.write("set -g default-terminal xterm-256color\nset -g status off\nset -g escape-time 0\n"
                    "set -g history-limit 0\n")
        subprocess.run(["tmux", "-L", SOCK, "kill-server"], capture_output=True)
        # the pane waits for Enter, so that recording starts before the program writes anything, and
        # waits again after it, so that the pane stays as the program left it
        script = f"/tmp/run-{name}.sh"
        write(script, f"read -s go\n{command}\nread -s done\n")
        subprocess.run(["tmux", "-L", SOCK, "-f", CONF, "new-session", "-d", "-s", "rec", "-x", str(cols), "-y", str(rows),
                        f"bash --norc {script}"], check=True)
        tmux("pipe-pane", "-t", "rec", "-O", f"cat > {self.raw}")
        time.sleep(0.3)
        tmux("send-keys", "-t", "rec", "Enter")

    def keys(self, *keys, wait=0.3):
        tmux("send-keys", "-t", "rec", *keys)
        time.sleep(wait)

    def type(self, text, wait=0.3):
        tmux("send-keys", "-t", "rec", "-l", text)
        time.sleep(wait)

    def settle(self, quiet=0.7, timeout=20):
        """Waits until the program has written nothing for `quiet` seconds."""
        end, last, since = time.time() + timeout, -1, time.time()
        while time.time() < end:
            size = os.path.getsize(self.raw) if os.path.exists(self.raw) else 0
            if size != last:
                last, since = size, time.time()
            elif time.time() - since >= quiet:
                return size
            time.sleep(0.05)
        raise RuntimeError(f"{self.name}: output did not stop within {timeout} s")

    def pgid(self):
        return os.getpgid(int(tmux("display", "-p", "-t", "rec", "#{pane_pid}").strip()))

    def checkpoint(self, label, freeze=False):
        if freeze:
            os.killpg(self.pgid(), signal.SIGSTOP)
        offset = self.settle()
        x, y, alt, visible, w, h = tmux("display", "-p", "-t", "rec",
            "#{cursor_x} #{cursor_y} #{alternate_on} #{cursor_flag} #{pane_width} #{pane_height}").split()
        screen = tmux("capture-pane", "-p", "-t", "rec").split("\n")[: int(h)]
        ansi = tmux("capture-pane", "-p", "-e", "-t", "rec").split("\n")[: int(h)]
        if offset != self.settle(quiet=0.2):
            raise RuntimeError(f"{self.name}/{label}: output arrived during the capture")
        if freeze:
            os.killpg(self.pgid(), signal.SIGCONT)
        self.events.append({"offset": offset, "checkpoint": {
            "label": label, "cols": int(w), "rows": int(h), "cursor": [int(x), int(y)],
            "alt": alt == "1", "cursorVisible": visible == "1", "screen": screen, "ansi": ansi}})
        print(f"  {self.name}: {label} at byte {offset}", flush=True)

    def resize(self, cols, rows):
        offset = self.settle()
        tmux("resize-window", "-t", "rec", "-x", str(cols), "-y", str(rows))
        self.events.append({"offset": offset, "resize": [cols, rows]})
        time.sleep(0.5)

    def finish(self):
        self.settle()
        tmux("pipe-pane", "-t", "rec")
        time.sleep(0.3)
        tmux("kill-server", check=False)
        versions = {p: subprocess.run(["sh", "-c", c], capture_output=True, text=True).stdout.strip().split("\n")[0]
                    for p, c in {"tmux": "tmux -V", "vim": "vim --version", "htop": "htop --version",
                                 "vttest": "dpkg-query -W -f '${Version}' vttest", "bash": "bash --version"}.items()}
        meta = {"name": self.name, "cols": self.cols, "rows": self.rows, "command": self.command, "term": "xterm-256color",
                "notes": self.notes, "versions": versions, "rawBytes": os.path.getsize(self.raw), "events": self.events}
        with open(os.path.join(self.out, self.name + ".json"), "w") as f:
            json.dump(meta, f, indent=1, ensure_ascii=False)
            f.write("\n")


def write(path, text):
    with open(path, "w") as f:
        f.write(text)


SAMPLE_C = """#include <stdio.h>
#include <stdlib.h>

/* A small program for the terminal recordings. */
struct point { int x, y; };

static int manhattan(struct point a, struct point b) {
    return abs(a.x - b.x) + abs(a.y - b.y);
}

int main(int argc, char **argv) {
    struct point p = {3, 4}, q = {-1, 7};
    const char *name = argc > 1 ? argv[1] : "world";
    for (int i = 0; i < 3; i++) {
        printf("hello, %s %d\\n", name, i);
    }
    printf("distance %d\\n", manhattan(p, q));
    return 0;
}
"""
NOTES = "Notes for the vim recording.\n\nUnicode: café, naïve, Ελληνικά, Русский, 日本語のテキスト, 한국어.\n" + \
        "".join(f"line {i}: the quick brown fox jumps over the lazy dog\n" for i in range(1, 41))
COLORS = r"""printf 'basic:'; for i in 0 1 2 3 4 5 6 7; do printf '\e[3%dm f%d\e[0m' $i $i; done; echo
printf 'bright:'; for i in 0 1 2 3 4 5 6 7; do printf '\e[9%dm f%d\e[0m' $i $i; done; echo
printf 'bg:'; for i in 0 1 2 3 4 5 6 7; do printf '\e[4%dm b%d \e[0m' $i $i; done; echo
for row in 0 1 2; do for i in $(seq $((16+row*36)) $((51+row*36))); do printf '\e[48;5;%dm \e[0m' $i; done; echo; done
for i in $(seq 0 4 76); do printf '\e[38;2;%d;%d;%dm#' $((i*3)) $((255-i*3)) 128; done; printf '\e[0m\n'
printf '\e[38:2::255:128:0mcolon rgb\e[0m \e[38:5:208mcolon 256\e[0m \e[4:3mcurly\e[0m \e[21mdouble\e[0m\n'
printf '\e[1mbold\e[0m \e[2mdim\e[0m \e[3mitalic\e[0m \e[4munder\e[0m \e[5mblink\e[0m \e[7minverse\e[0m \e[8mhidden\e[0m \e[9mstrike\e[0m \e[53mover\e[0m\n'
printf '\e[1;3;4;31;43mall at once\e[22;23;24;39;49m reset parts\e[0m\n'
printf '\e[44mblue to the end\e[K\e[0m\n'
"""
TEXT = r"""printf 'tabs:\ta\tbb\tccc\tdddd|\n'
printf 'wide: 日本語テキスト|\nmixed: a日b本c|\n'
printf 'combining: cafe\xcc\x81 n\xcc\x83 a\xcc\x8a\xcc\x81|\n'
printf 'emoji: \xf0\x9f\x99\x82 \xe2\x9c\x85 \xe2\x9a\xa1 x|\n'
printf 'graphics: \e(0lqqqqk\e(B ascii \e(0x\e(B|\n'
printf '\e[5;10Habsolute\e[2;50Hrow 2\e[24;1H'
"""


def shell(out):
    write("/tmp/colors.sh", COLORS)
    write("/tmp/text.sh", TEXT)
    r = Recorder(out, "bash", 80, 24, "HISTFILE=/dev/null PS1='\\[\\e[1;32m\\]term\\[\\e[0m\\]:\\[\\e[1;34m\\]\\w\\[\\e[0m\\]\\$ ' bash --norc -i",
                 notes="bash with readline: prompt, colours and attributes, wrapping, scrolling, tabs, wide and combining characters, line drawing, editing")
    r.checkpoint("prompt")
    r.type("bash /tmp/colors.sh\n"); r.checkpoint("colours and attributes")
    r.type("echo $(seq -s ' ' 1 45)\n"); r.checkpoint("a wrapped line")
    r.type("seq 1 30\n"); r.checkpoint("scrolled")
    r.type("clear; bash /tmp/text.sh\n"); r.checkpoint("tabs, wide, combining, graphics, absolute moves")
    r.type("clear\n"); r.type("echo hello wrld 12345")
    r.keys("Left", "Left", "Left", "Left", "Left", "Left", "Left", "Left", "Left")
    r.type("o"); r.keys("C-a"); r.type("# "); r.keys("C-e")
    r.checkpoint("readline editing")
    r.keys("C-u"); r.type("printf 'x%.0s' $(seq 1 100); echo; " + "echo " + "w" * 120 + "\n")
    r.checkpoint("long input and output")
    r.type("exit\n")
    r.finish()


def vim(out):
    write("/tmp/sample.c", SAMPLE_C)
    write("/tmp/notes.txt", NOTES)
    r = Recorder(out, "vim", 80, 24, "vim -N /tmp/sample.c", notes="vim 9.0 with Debian's defaults.vim: syntax colours, splits, search, insert, help, a resize")
    r.checkpoint("open")
    r.type(":set number hlsearch\r"); r.checkpoint("numbers")
    r.type("/printf\r"); r.checkpoint("search")
    r.type(":vsplit /tmp/notes.txt\r"); r.checkpoint("vertical split")
    r.keys("C-w", "l"); r.type("G"); r.checkpoint("bottom of the other file")
    r.type("oInserted: üñíçødé and 日本 and ok\x1b"); r.checkpoint("inserted text")
    r.type(":help windows\r", wait=1.0); r.checkpoint("help")
    r.resize(100, 30); r.checkpoint("resized to 100x30")
    r.type(":only\r"); r.keys("C-d"); r.checkpoint("scrolled half a page")
    r.type(":qa!\r"); r.checkpoint("after quitting")
    r.finish()


def htop(out):
    r = Recorder(out, "htop", 100, 30, "htop -d 10", notes="htop 3.2: meters, process list, tree view, setup screen; checkpoints taken with htop stopped")
    time.sleep(2)
    r.checkpoint("start", freeze=True)
    r.keys("t", wait=1); r.checkpoint("tree", freeze=True)
    r.keys("F2", wait=1); r.checkpoint("setup", freeze=True)
    r.keys("Down", "Down", "Right", wait=1); r.checkpoint("setup page", freeze=True)
    r.keys("Escape", wait=1); r.keys("q", wait=1)
    r.checkpoint("after quitting")
    r.finish()


def nested_tmux(out):
    write("/tmp/inner.conf", "set -g default-terminal xterm-256color\nset -g status-interval 0\nset -g status-right ' arcdesk '\n"
                             "set -g status-style bg=blue,fg=white\nset -g pane-active-border-style fg=green\nset -g escape-time 0\n")
    r = Recorder(out, "tmux", 80, 24, "env -u TMUX tmux -L inner -f /tmp/inner.conf new-session bash --norc",
                 notes="tmux 3.3 inside the recording tmux: status line, split panes, zoom, a second window")
    time.sleep(0.5)
    r.checkpoint("start")
    r.type("ls -l --color=always /etc/ | head -30\n"); r.checkpoint("listing")
    r.keys("C-b", "%", wait=0.8); r.checkpoint("split left-right")
    r.type("seq 1 40\n"); r.checkpoint("scrolling in the right pane")
    r.keys("C-b", '"', wait=0.8); r.type("printf '\\e[1;31mred\\e[0m \\e[44mblue\\e[0m 日本\\n'\n"); r.checkpoint("three panes")
    r.keys("C-b", "z", wait=0.8); r.checkpoint("zoomed")
    r.keys("C-b", "z", wait=0.5); r.keys("C-b", "c", wait=0.8); r.type("echo second window\n"); r.checkpoint("second window")
    r.keys("C-b", "p", wait=0.8); r.checkpoint("back to the first window")
    r.type("tmux -L inner kill-server\n", wait=1.0)
    r.checkpoint("after quitting")
    r.finish()


def vttest(out):
    r = Recorder(out, "vttest", 80, 24, "vttest", notes="vttest 2.7: menu 1 (cursor movement) and menu 2 (screen features); tmux has no 132 columns, so those screens clear instead")
    r.checkpoint("menu")
    for menu in ("1", "2"):
        r.type(menu + "\r", wait=0.5)
        for i in range(1, 40):
            r.checkpoint(f"menu {menu} screen {i}")
            if "Enter choice number" in "\n".join(r.events[-1]["checkpoint"]["screen"]):
                break
            r.type("\r", wait=0.4)
    r.type("0\r", wait=0.5)
    r.checkpoint("after quitting")
    r.finish()


SCENARIOS = {"bash": shell, "vim": vim, "htop": htop, "tmux": nested_tmux, "vttest": vttest}

if __name__ == "__main__":
    out = sys.argv[1]
    for name in sys.argv[2:] or SCENARIOS:
        print(f"recording {name}", flush=True)
        SCENARIOS[name](out)
