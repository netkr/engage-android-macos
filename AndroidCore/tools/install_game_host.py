"""Install this build and stage local Engage 2.0.0 files on a chosen ADB device."""
import argparse
import hashlib
from pathlib import Path
import subprocess
from local_workspace import dependency_root
from version import VERSION

CORE = Path(__file__).resolve().parents[1]
PACKAGE = "com.engage.portable"
REMOTE = f"/sdcard/Android/data/{PACKAGE}/files"


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--adb", default="adb")
    ap.add_argument("--adb-port", type=int, help="Port of a private ADB server")
    ap.add_argument("--serial", required=True)
    ap.add_argument("--stage-only", action="store_true", help="Install and transfer files without opening the Activity")
    ap.add_argument("--game", type=Path, default=dependency_root() / "Game")
    ap.add_argument("--romfs", type=Path, default=CORE / "build/data/romfs.bin")
    args = ap.parse_args()
    adb = [args.adb]
    if args.adb_port:
        adb.extend(["-P", str(args.adb_port)])
    adb.extend(["-s", args.serial])

    def run(*words):
        subprocess.run([*adb, *map(str, words)], check=True)

    def size(path):
        out = subprocess.run([*adb, "shell", "stat", "-c", "%s", path], capture_output=True, text=True)
        return int(out.stdout.strip()) if out.returncode == 0 and out.stdout.strip().isdigit() else -1

    def readable_by_app(path, mode):
        # On the Google emulator, scoped storage preserves shell ownership on
        # shell-created entries. Keep the enclosing app directory private.
        owner = subprocess.check_output([*adb, "shell", "stat", "-c", "%u", path], text=True).strip()
        if owner == shell_uid:
            run("shell", "chmod", mode, path)

    def send(src, dest):
        if size(dest) == src.stat().st_size:
            print("Checking existing file:", dest, flush=True)
            remote = subprocess.run([*adb, "shell", "sha256sum", dest], check=True,
                                    capture_output=True, text=True).stdout.split()
            with src.open("rb") as stream:
                digest = hashlib.file_digest(stream, "sha256").hexdigest()
            if remote and remote[0] == digest:
                print("Already verified:", dest, flush=True)
                return
        run("push", "-Z", src, dest + ".upload")
        if size(dest + ".upload") != src.stat().st_size:
            raise IOError("Incomplete ADB upload: " + dest)
        run("shell", "mv", dest + ".upload", dest)

    files = [(args.game / "exefs" / name, REMOTE + "/exefs/" + name)
             for name in ("main", "main.npdm", "rtld", "subsdk0", "sdk")]
    files.append((args.romfs, REMOTE + "/romfs.bin"))
    if not all(path.is_file() for path, _ in files):
        ap.error("Generate the Android RomFS image and provide the local ExeFS first.")
    run("install", "--abi", "arm64-v8a", "-r", CORE / f"build/engage-android-v{VERSION}-arm64.apk")
    run("shell", "am", "force-stop", PACKAGE)
    run("shell", "mkdir", "-p", REMOTE + "/exefs")
    shell_uid = subprocess.check_output([*adb, "shell", "id", "-u"], text=True).strip()
    readable_by_app(REMOTE + "/exefs", "0755")
    for src, dest in files:
        send(src, dest)
        readable_by_app(dest, "0644")
    run("shell", "touch", REMOTE + "/spike.on", REMOTE + "/log_external")
    for flag in ("spike.on", "log_external"):
        readable_by_app(REMOTE + "/" + flag, "0644")
    if not args.stage_only:
        run("shell", "am", "start", "-W", "-n", PACKAGE + "/dev.teton.somniel.SomnielActivity")


if __name__ == "__main__":
    main()
