#!/usr/bin/env python3
"""Execution plan 5.10: secrets are kept encrypted with a Keystore key, survive a restart, stay out of
backups, and never reach the logs, in the emulator.

Starts the VNC test desktop (VNC password) and the SSH test server (a password and a key) in
Docker on this machine, each with fresh random secrets. The app's data is cleared, then given
three secrets the way an earlier version, or a developer, would have left them:
  - an SSH private key in 5.7's unencrypted file storage, to be moved into encrypted storage;
  - the VNC password and an SSH password in an import file (`files/secrets-import`), which the
    app takes in and wipes until its phone UI (5.9) asks for them.
The config has a VNC screen and two terminals on the same SSH server: one logs in with the
password, the other with the key. Checks:
  - all three connect, with the password and the key (sshd's log says which);
  - after the start, no file the app keeps holds a secret in plaintext: no unencrypted key, no
    import file, no password; the encrypted files hold ciphertext only;
  - after the app is stopped and started again, all three connect again from the stored secrets;
  - Android refuses to back the app up (`bmgr backupnow`);
  - no secret appears in the logs (all logcat buffers) or the app's status.

  .venv/bin/python android/testinfra/device/check-secrets.py --out /tmp/c510      # from the repo root
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import os
import secrets as rnd
import string
import subprocess
import sys
import tempfile
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
_spec = importlib.util.spec_from_file_location("compare_render", HERE / "compare-render.py")
cr = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(cr)
_spec = importlib.util.spec_from_file_location("check_vnc", HERE / "check-vnc.py")
cv = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(cv)

PKG = cr.PKG
VNC = "arcdesk-secrets-vnc"
SSH = "arcdesk-secrets-ssh"
VNC_PORT = 5901
SSH_PORT = 2223


def docker(*args: str, check: bool = True) -> str:
    return subprocess.run(["docker", *args], capture_output=True, text=True, check=check).stdout


def password(n: int) -> str:
    return "".join(rnd.choice(string.ascii_letters + string.digits) for _ in range(n))


def put(path: str, data: bytes) -> None:
    """Writes one of the app's files through stdin, so no secret is on a command line."""
    cr.adb("shell", f"run-as {PKG} sh -c 'cat > {path}'", stdin=data)


def secrets_line(s: dict) -> dict:
    line = next((ln for ln in s["lines"] if ln.startswith("secrets ")), "")
    return dict(kv.split("=", 1) for kv in line.split()[1:] if "=" in kv)


def accepted() -> list[str]:
    log = subprocess.run(["docker", "logs", SSH], capture_output=True, text=True).stderr
    return [ln for ln in log.splitlines() if "Accepted " in ln]


def connected(s: dict) -> bool:
    lines = s["lines"]
    return (sum(" open=true" in ln for ln in lines if ln.startswith("term=")) == 2 and s.get("connected") == "true"
            and all(v["settled"] == "true" for v in cv.vnc_sources(s).values()))


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    serial = os.environ.get("ANDROID_SERIAL") or next(
        ln.split()[0] for ln in cr.adb("devices").decode().splitlines()[1:] if ln.endswith("device") and ln.startswith("emulator-"))
    os.environ["ANDROID_SERIAL"] = serial
    if not serial.startswith("emulator-"):
        raise SystemExit("this check runs on the emulator (it reaches the Mac at 10.0.2.2)")
    out = Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    result: dict = {"device": serial}
    ok = True

    vnc_pw, ssh_pw = password(8), password(16)        # VNC authentication uses 8 characters
    with tempfile.TemporaryDirectory() as tmp:
        subprocess.run(["ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-C", "migrated", "-f", f"{tmp}/k"], check=True)
        private = Path(f"{tmp}/k").read_bytes()
        public = Path(f"{tmp}/k.pub").read_text().strip()
        fingerprint = subprocess.run(["ssh-keygen", "-lf", f"{tmp}/k.pub"], capture_output=True, text=True, check=True).stdout.split()[1]
    # what must never be readable: the passwords, and every line of the private key's body
    needles = {"vnc password": vnc_pw, "ssh password": ssh_pw, "key header": "PRIVATE KEY"}
    for i, ln in enumerate(private.decode().splitlines()[1:-1]):
        needles[f"key line {i}"] = ln

    def leaks(text: str) -> list[str]:
        return [name for name, n in needles.items() if n in text]

    for n in (VNC, SSH):
        docker("rm", "-f", n, check=False)
    os.environ["VNC_PASSWORD"] = vnc_pw              # passed on from the environment, not the command line
    docker("run", "--rm", "-d", "--name", VNC, "-p", f"127.0.0.1:{VNC_PORT}:{VNC_PORT}", "-e", "VNC_PASSWORD", "arcdesk-vnc-test")
    docker("run", "--rm", "-d", "--name", SSH, "-p", f"127.0.0.1:{SSH_PORT}:22", "arcdesk-ssh-test")
    backup_was = cr.shell("bmgr enabled").strip()
    try:
        for _ in range(100):
            if subprocess.run(["docker", "exec", SSH, "bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/22"], capture_output=True).returncode == 0:
                break
            time.sleep(0.2)
        subprocess.run(["docker", "exec", "-i", SSH, "chpasswd"], input=f"arcdesk:{ssh_pw}\n", text=True, check=True)
        docker("exec", SSH, "sh", "-c", f"echo '{public}' > /home/arcdesk/.ssh/authorized_keys && "
               "chown arcdesk:arcdesk /home/arcdesk/.ssh/authorized_keys && chmod 600 /home/arcdesk/.ssh/authorized_keys")
        trust = ",".join(docker("exec", SSH, "ssh-keygen", "-lf", f"/etc/ssh/ssh_host_{t}_key.pub").split()[1] for t in ("ed25519", "ecdsa", "rsa"))

        cfg = json.loads((cr.REPO / "testdata/config/triple_follow.json").read_text())
        base = cfg["screens"][1]
        cfg["mode"] = "anchored"
        cfg["screens"] = [base | {"name": "Pw", "source": "ssh:pw", "yaw": -25, "width": 0.5},
                          base | {"name": "Desk", "source": "vnc:desk#0", "yaw": 0, "width": 0.5},
                          base | {"name": "Key", "source": "ssh:keyed", "yaw": 25, "width": 0.5}]
        ssh = {"kind": "ssh", "address": "10.0.2.2", "port": SSH_PORT, "user": "arcdesk"}
        cfg["hosts"] = [ssh | {"id": "pw", "command": "tmux -u new -A -s pw"},
                        ssh | {"id": "keyed", "command": "tmux -u new -A -s keyed"},
                        {"id": "desk", "kind": "vnc", "address": "10.0.2.2", "port": VNC_PORT}]
        (out / "config.json").write_text(json.dumps(cfg, indent=1))

        # a fresh app: its data, and its Keystore key, cleared
        cr.shell(f"am force-stop {PKG}")
        cr.shell(f"pm clear {PKG}")
        # clearing revokes it, and the activity's request for it would sit on top of everything after
        cr.shell(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS 2>/dev/null || true")     # Android 13 and later only
        cr.shell(f"run-as {PKG} mkdir -p files/ssh/keys")
        put("files/config.json", json.dumps(cfg).encode())
        # 5.7's unencrypted key storage
        name = fingerprint.encode().hex()[:64]
        put(f"files/ssh/keys/{name}.key", private)
        put(f"files/ssh/keys/{name}.properties", "\n".join([
            f"id={fingerprint}", "type=ssh-ed25519", f"fingerprint={fingerprint}", f"publicKey={public}",
            "comment=migrated", "encrypted=false"]).encode() + b"\n")
        put("files/secrets-import", f"vnc-password:desk={vnc_pw}\nssh-password:pw={ssh_pw}\n".encode())
        cr.adb("emu", "multidisplay", "add", "1", "1920", "1080", "240", "0")
        cr.shell("svc power stayon true")
        cr.shell("input keyevent KEYCODE_WAKEUP")
        cr.shell("wm dismiss-keyguard")

        cr.shell(f"am start -n {PKG}/.MainActivity --ez start true --es sshTrust {trust}")
        s = cv.wait("the desktop and both terminals", connected, 60)
        sec = secrets_line(s)
        result["first_start"] = sec
        logins = accepted()
        result["sshd"] = logins
        print(f"first start: {sec}")
        print("sshd: " + "; ".join(ln.split("]: ", 1)[-1] for ln in logins))
        ok &= sec.get("imported") == "2" and sec.get("migrated") == "1" and sec.get("count") == "3"
        ok &= s.get("sshKeyFingerprint") == fingerprint
        ok &= any("Accepted password for arcdesk" in ln for ln in logins)
        ok &= any("Accepted publickey for arcdesk" in ln and fingerprint in ln for ln in logins)
        sessions = docker("exec", "-u", "arcdesk", SSH, "tmux", "ls", "-F", "#{session_name}").split()
        ok &= sorted(sessions) == ["keyed", "pw"]

        # nothing secret left in plaintext in the app's files
        files = cr.shell(f"run-as {PKG} find . -type f").split()
        disk = cr.adb("shell", f"run-as {PKG} sh -c 'find . -type f -exec cat {{}} +'").decode("latin-1")
        result["files"] = files
        left = leaks(disk)
        plain = [f for f in files if f.endswith(".key") or f.endswith("secrets-import")]
        print(f"the app's files: {len(files)}, {sum('/secrets/' in f for f in files)} of them encrypted secrets; "
              f"plaintext secrets in them: {left or 'none'}; unencrypted key or import files: {plain or 'none'}")
        ok &= not left and not plain

        # a restart: everything comes back from the encrypted store
        n_logins = len(logins)
        # (-S stops the app first; a plain start just after a force-stop can reach the closing activity and be lost)
        cr.shell(f"am start -S -W -n {PKG}/.MainActivity --ez start true --es sshTrust {trust}")
        s = cv.wait("the desktop and both terminals after a restart", connected, 60)
        sec = secrets_line(s)
        result["after_restart"] = sec
        again = accepted()[n_logins:]
        print(f"after a restart: {sec}; sshd: " + "; ".join(ln.split("]: ", 1)[-1] for ln in again))
        ok &= sec.get("imported") == "0" and sec.get("migrated") == "0" and sec.get("count") == "3"
        ok &= any("Accepted password" in ln for ln in again) and any("Accepted publickey" in ln for ln in again)

        # no backups
        cr.shell("bmgr enable true")
        backup = cr.shell(f"bmgr backupnow {PKG}")
        result["backup"] = backup.strip().splitlines()
        flags = next((ln.strip() for ln in cr.shell(f"dumpsys package {PKG}").splitlines() if ln.strip().startswith("flags=")), "")
        print(f"backup: {[ln for ln in result['backup'] if PKG in ln]}; package {flags}")
        ok &= f"Package {PKG} with result: Backup is not allowed" in backup and "ALLOW_BACKUP" not in flags

        # nothing secret in the logs or the status
        log = cr.adb("logcat", "-d", "-b", "all").decode("utf-8", "replace")
        status = "\n".join(cr.status()["lines"])
        left = leaks(log) + leaks(status)
        print(f"secrets in {len(log.splitlines())} log lines and the status: {left or 'none'}")
        ok &= not left
    finally:
        cr.shell(f"bmgr enable {'true' if 'enabled' in backup_was and 'disabled' not in backup_was else 'false'}")
        for n in (VNC, SSH):
            docker("rm", "-f", n, check=False)
    result["pass"] = bool(ok)
    (out / "results.json").write_text(json.dumps(result, indent=1))
    print("PASS" if ok else "FAIL")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
