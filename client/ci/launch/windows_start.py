import hashlib
import os
import subprocess
import sys
import tempfile
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
HELPER = "moe.vitamin.minecraft.mcp.orchestrator.client.StartAndLeave"
REFUSED = 23
HIGH = "S-1-16-12288"


def helper(java, jar, lines):
    began = time.monotonic()
    done = subprocess.run([str(java), "-cp", str(jar), HELPER], input="\n".join(lines).encode(),
                          capture_output=True, timeout=60)
    return done.returncode, done.stdout.decode(errors="replace").strip(), time.monotonic() - began


def main():
    jar = Path(sys.argv[1]).resolve()
    record = Path(sys.argv[2]).resolve()
    java = Path(os.environ["JAVA_HOME"]) / "bin/java.exe"
    said = []
    failed = []

    def say(line):
        print(line, flush=True)
        said.append(line)
        record.write_text("\n".join(said) + "\n", encoding="utf-8")

    def check(holds, what):
        say(f"{'ok' if holds else 'FAILED'}: {what}")
        if not holds:
            failed.append(what)

    say(f"jar sha256={hashlib.sha256(jar.read_bytes()).hexdigest()}")
    say(subprocess.run([str(java), "-version"], capture_output=True, text=True).stderr.strip())
    work = Path(tempfile.mkdtemp())
    marker = work / "a marker & (1) ^x"
    code, answer, took = helper(java, jar, [str(java), str(HERE / "Left.java"), str(marker)])
    say(f"start: exit={code} seconds={took:.1f} answer={answer!r}")
    check(code == 0, "the helper says it started the program")
    deadline = time.monotonic() + 90
    while not marker.exists() and time.monotonic() < deadline:
        time.sleep(0.2)
    check(marker.exists(), "the program ran on after the helper had ended")
    if marker.exists():
        say(marker.read_text(encoding="utf-8"))
    no_program = work / "not-a-program.exe"
    no_program.write_text("text")
    code, answer, took = helper(java, jar, [str(no_program), "--launch", "one"])
    say(f"refusal: exit={code} seconds={took:.1f} answer={answer!r}")
    check(code == REFUSED and answer != "", "a file that is no program is refused with 23 and a reason")
    rights = subprocess.run([str(java), "-cp", str(jar), str(HERE / "Rights.java")], capture_output=True, text=True,
                            timeout=180)
    say(rights.stdout.strip() or rights.stderr.strip())
    check(f"integrity={HIGH}" in rights.stdout, "this runner runs at high integrity")
    check("launcher=LAUNCH_FAILED" in rights.stdout and "administrator rights" in rights.stdout,
          "the launcher refuses to start anything with these rights")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
