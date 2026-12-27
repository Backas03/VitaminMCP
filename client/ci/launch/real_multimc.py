import hashlib
import json
import os
import queue
import re
import secrets
import shutil
import socket
import subprocess
import sys
import tarfile
import threading
import time
import urllib.request
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
sys.path.insert(0, str(HERE))

import stand_in
import trial

BUILD = "5.0.4344"
ARCHIVE = "https://files.multimc.org/downloads/archive/" + BUILD + "/MultiMC-" + BUILD + "-"
ARCHIVES = {
    "linux": ARCHIVE + "linux-x86_64-qt5.tar.gz",
    "win32": ARCHIVE + "windows-x86-qt5.15.zip",
    "darwin": ARCHIVE + "macos-x86_64-qt5.15.tar.gz",
}
WINDOWS = sys.platform == "win32"
MAC = sys.platform == "darwin"


def settings_text(java, host):
    return "".join(f"{key}={value}\n" for key, value in (
        ("Language", "en_US"), ("Theme", "system"), ("UpdateTier", "stable"), ("AutoUpdate", "false"),
        ("LastHostname", host), ("JavaPath", Path(java).as_posix())))


def program_in(folder, system):
    name = {"win32": "MultiMC.exe", "darwin": "Contents/MacOS/MultiMC"}.get(system, "MultiMC")
    found = sorted((p for p in Path(folder).rglob(Path(name).name)
                    if p.is_file() and p.as_posix().endswith(name)), key=lambda p: len(p.parts))
    if not found:
        raise SystemExit(f"no {name} under {folder}")
    return found[0]


def data_of(program, system):
    return program.parents[2] / "Data" if system == "darwin" else program.parent


class Record:

    def __init__(self, folder):
        self.folder = folder
        folder.mkdir(parents=True, exist_ok=True)

    def say(self, line):
        print(line, flush=True)
        with (self.folder / "report.txt").open("a", encoding="utf-8") as report:
            report.write(line + "\n")


def fetch(record, work):
    url = ARCHIVES[sys.platform]
    archive = work / url.rsplit("/", 1)[1]
    request = urllib.request.Request(url, headers={"User-Agent": "vitaminmcp-ci"})
    with urllib.request.urlopen(request, timeout=600) as answer, archive.open("wb") as file:
        shutil.copyfileobj(answer, file)
    record.say(f"multimc: version={BUILD} url={url} bytes={archive.stat().st_size} "
               f"sha256={hashlib.sha256(archive.read_bytes()).hexdigest()}")
    unpacked = work / "multimc"
    if url.endswith(".zip"):
        with zipfile.ZipFile(archive) as packed:
            packed.extractall(unpacked)
    else:
        with tarfile.open(archive) as packed:
            packed.extractall(unpacked, filter="tar")
    return program_in(unpacked, sys.platform)


def running(program):
    if WINDOWS:
        listed = subprocess.run(["tasklist", "/FI", "IMAGENAME eq MultiMC.exe", "/FO", "CSV", "/NH"],
                                capture_output=True, text=True).stdout
        return [int(line.split('","')[1]) for line in listed.splitlines() if line.startswith('"MultiMC.exe"')]
    listed = subprocess.run(["ps", "-axo", "pid=,command="], capture_output=True, text=True).stdout
    return multimc_in(listed, str(program.parent))


def multimc_in(listed, root):
    itself = re.compile(re.escape(root) + r"/(bin/)?MultiMC( |$)")
    lines = [line.split(None, 1) for line in listed.splitlines()]
    return [int(line[0]) for line in lines if len(line) == 2 and itself.match(line[1])]


def leftovers_in(listed, root):
    found = []
    for line in listed.splitlines():
        parts = line.split(None, 2)
        if len(parts) != 3 or "real_multimc" in parts[2]:
            continue
        zombie = parts[1].startswith("Z") and ("MultiMC" in parts[2] or parts[2].startswith("[sh]"))
        if zombie or root in parts[2]:
            found.append(line.strip())
    return found


def leftovers(program):
    if WINDOWS:
        return running(program)
    listed = subprocess.run(["ps", "-axo", "pid=,stat=,command="], capture_output=True, text=True).stdout
    return leftovers_in(listed, str(program.parent))


def message_of(answer):
    try:
        return json.loads(answer[1]).get("message", "")
    except (ValueError, AttributeError):
        return ""


def request_faults(mac, opened, answer):
    wanted = "not_taken" if mac and opened else "waiting_for_launcher"
    asked = "quit MultiMC" if wanted == "not_taken" else "look at MultiMC"
    if status_in(answer) != wanted:
        return [f"a new request with MultiMC {'open' if opened else 'closed'} wanted {wanted}: {answer[1]}"]
    return [] if asked in message_of(answer) else [f"the answer does not say '{asked}': {answer[1]}"]


def cannot_run_faults(answer):
    error, text = answer
    if error and "launch_failed" in text and "code 127" in text:
        return []
    return [f"a MultiMC that cannot run wanted launch_failed with code 127 at once: {text}"]


def quit_and_ask_again(record, mcp, program, data):
    app = program.parents[2]
    try:
        asked = subprocess.run(["osascript", "-e", f'tell application "{app}" to quit'], capture_output=True,
                               text=True, timeout=60)
        record.say(f"asked MultiMC to quit: exit={asked.returncode} {asked.stderr.strip()[-300:]}")
    except subprocess.TimeoutExpired:
        record.say("asked MultiMC to quit: no answer in 60 s")
    if not until(30, lambda: not running(program)):
        return ["MultiMC did not quit when asked as with Cmd+Q"]
    answer = mcp.tool(record, "client_launch", {"session": "lab"})
    arrived = until(30, lambda: launches_in(data / "MultiMC-0.log") > 0)
    record.say(f"after quitting, the new request arrived: {'yes' if arrived else 'no'}")
    faults = request_faults(True, False, answer)
    return faults if arrived else [*faults, "the request after quitting left no LaunchController in the log"]




def close(record, program):
    for pid in running(program):
        if WINDOWS:
            subprocess.run(["taskkill", "/T", "/F", "/PID", str(pid)], stdout=subprocess.DEVNULL)
        else:
            try:
                os.kill(pid, 9)
            except ProcessLookupError:
                pass
    deadline = time.monotonic() + 30
    while running(program) and time.monotonic() < deadline:
        time.sleep(0.5)
    record.say(f"closed: left={running(program)}")


WINDOWS_PICTURE = (
    "Add-Type -AssemblyName System.Windows.Forms,System.Drawing;"
    "$area=[System.Windows.Forms.SystemInformation]::VirtualScreen;"
    "$image=New-Object System.Drawing.Bitmap $area.Width,$area.Height;"
    "[System.Drawing.Graphics]::FromImage($image).CopyFromScreen($area.Location,[System.Drawing.Point]::Empty,"
    "$area.Size);$image.Save($env:PICTURE)")


def window_titles():
    if WINDOWS:
        import ctypes
        from ctypes import wintypes
        user = ctypes.windll.user32
        titles = []

        @ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)
        def each(window, _):
            if user.IsWindowVisible(window):
                text = ctypes.create_unicode_buffer(256)
                user.GetWindowTextW(window, text, 256)
                if text.value:
                    titles.append(text.value)
            return True

        user.EnumWindows(each, 0)
        return titles
    if MAC:
        return ["not listed on macOS, see the picture"]
    listed = subprocess.run(["xdotool", "search", "--onlyvisible", "--name", ".", "getwindowname", "%@"],
                            capture_output=True, text=True)
    return listed.stdout.split("\n")[:-1] or [listed.stderr.strip()]


def picture(record, name):
    file = record.folder / f"{name}.png"
    if WINDOWS:
        done = subprocess.run(["powershell", "-NoProfile", "-Command", WINDOWS_PICTURE],
                              env={**os.environ, "PICTURE": str(file)}, capture_output=True, text=True)
    else:
        done = subprocess.run(["screencapture", "-x", str(file)] if MAC else ["import", "-window", "root", str(file)],
                              capture_output=True, text=True)
    record.say(f"picture {name}: taken={file.is_file()} {done.stderr.strip()[-300:]} windows={window_titles()}")


def free_port():
    with socket.socket() as free:
        free.bind(("127.0.0.1", 0))
        return free.getsockname()[1]


class Server:

    def __init__(self, work, version, agent, home):
        directory = work / f"server-{version}"
        plugin = directory / "plugins/VitaminMCP"
        plugin.mkdir(parents=True)
        pin = json.loads((HERE.parent / "paper.json").read_text(encoding="utf-8"))[version]
        stand_in.download(f"https://fill-data.papermc.io/v1/objects/{pin['sha256']}/{pin['file']}",
                          directory / "paper.jar", pin["sha256"])
        shutil.copy(agent, directory / "plugins/VitaminMCP.jar")
        self.agent_port = free_port()
        (plugin / "config.yml").write_text(
            f'bind-address: "127.0.0.1"\nport: {self.agent_port}\nauth-token: "{secrets.token_hex(24)}"\n'
            "local-handshake: true\nread-only: false\n")
        (directory / "eula.txt").write_text("eula=true\n")
        (directory / "server.properties").write_text(
            f"server-ip=127.0.0.1\nserver-port={free_port()}\nonline-mode=false\nlevel-type=minecraft\\:flat\n"
            "view-distance=4\n")
        java = trial.java(25 if version.startswith("26.") else 21)
        self.ready = threading.Event()
        self.process = subprocess.Popen([str(java), "-Xmx1G", "-jar", "paper.jar", "nogui"], cwd=directory,
                                        env={**os.environ, "VITAMINMCP_HOME": str(home)}, stdin=subprocess.PIPE,
                                        stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, errors="replace")
        self.log = work / "record" / f"server-{version}.log"
        threading.Thread(target=self.read, daemon=True).start()
        if not self.ready.wait(300):
            raise SystemExit(f"the {version} server did not start, see {self.log}")

    def read(self):
        with self.log.open("w", encoding="utf-8") as log:
            for line in self.process.stdout:
                log.write(line)
                log.flush()
                if "Done (" in line:
                    self.ready.set()

    def stop(self):
        if self.process.poll() is None:
            self.process.stdin.write("stop\n")
            self.process.stdin.flush()
            try:
                self.process.wait(60)
            except subprocess.TimeoutExpired:
                self.process.kill()


class Mcp:

    def __init__(self, jar, environment, log):
        self.process = subprocess.Popen([str(trial.java(21)), "-jar", str(jar)], env={**os.environ, **environment},
                                        stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=log.open("w"),
                                        text=True, encoding="utf-8")
        self.answers = queue.Queue()
        self.number = 0
        threading.Thread(target=self.read, daemon=True).start()
        self.request("initialize", {"protocolVersion": "2025-06-18", "capabilities": {},
                                    "clientInfo": {"name": "vitaminmcp-ci", "version": "1"}})
        self.send({"jsonrpc": "2.0", "method": "notifications/initialized"})

    def read(self):
        for line in self.process.stdout:
            self.answers.put(json.loads(line))

    def send(self, message):
        self.process.stdin.write(json.dumps(message) + "\n")
        self.process.stdin.flush()

    def request(self, method, parameters):
        self.number += 1
        self.send({"jsonrpc": "2.0", "id": self.number, "method": method, "params": parameters})
        while True:
            answer = self.answers.get(timeout=120)
            if answer.get("id") == self.number:
                return answer

    def tool(self, record, name, arguments):
        began = time.monotonic()
        answer = self.request("tools/call", {"name": name, "arguments": arguments})
        result = answer.get("result", {})
        text = " ".join(part.get("text", "") for part in result.get("content", []) if part.get("type") == "text")
        error = result.get("isError", "error" in answer)
        record.say(f"{name} {json.dumps(arguments)}: seconds={time.monotonic() - began:.0f} "
                   f"error={error} {text or json.dumps(answer.get('error'))}")
        return error, text

    def close(self):
        self.process.stdin.close()
        try:
            self.process.wait(30)
        except subprocess.TimeoutExpired:
            self.process.kill()


def until(seconds, probe):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        if probe():
            return True
        time.sleep(0.5)
    return False


def open_plain(record, command, data):
    log = data / "MultiMC-0.log"
    log.unlink(missing_ok=True)
    said = record.folder / "multimc-output.log"
    with said.open("a+", encoding="utf-8", errors="replace") as output:
        start = output.seek(0, os.SEEK_END)
        started = subprocess.Popen([str(part) for part in command], cwd=data, stdin=subprocess.DEVNULL,
                                   stdout=output, stderr=subprocess.STDOUT)
        until(120, lambda: main_window_shown(log) or started.poll() not in (None, 0))
        shown = main_window_shown(log)
        output.seek(start)
        lines = output.read().splitlines()
    record.say(f"opened by hand: main window shown={shown} exit={started.poll()}")
    for line in lines[-40:]:
        record.say(f"  output: {line[-300:]}")
    return shown


def main_window_shown(log):
    return log.is_file() and "Main window shown" in log.read_text(errors="replace")


def missing_libraries(record, program):
    if not sys.platform.startswith("linux"):
        return
    folder = program.parent
    for file in [*folder.glob("bin/MultiMC"), *sorted(folder.glob("plugins/*/*.so"))]:
        listed = subprocess.run(["ldd", str(file)], capture_output=True, text=True,
                                env={**os.environ, "LD_LIBRARY_PATH": str(folder / "bin")}).stdout
        for line in listed.splitlines():
            if "not found" in line:
                record.say(f"  missing for {file.name}: {line.strip()}")


def where_multimc_wrote(record, work, data, written):
    settings = data / "multimc.cfg"
    record.say(f"data folder of the product={data}: MultiMC-0.log={(data / 'MultiMC-0.log').is_file()} "
               f"multimc.cfg rewritten={settings.is_file() and settings.read_text(encoding='utf-8') != written}")
    for root in (work / "multimc", Path.home() / "Library/Application Support"):
        for file in sorted(root.rglob("*")) if root.is_dir() else []:
            if file.name in ("MultiMC-0.log", "multimc.cfg"):
                record.say(f"  found: {file}")


def own_instances(data):
    return sorted(marker.parent.name for marker in data.glob("instances/*/vitaminmcp.properties")
                  if not marker.parent.name.endswith(".tmp"))


def status_in(answer):
    error, text = answer
    if error:
        return None
    try:
        return json.loads(text).get("status")
    except (ValueError, AttributeError):
        return None


def shortfalls(shown, session, launches, instances):
    found = []
    if not all(shown):
        found.append("MultiMC did not show its main window")
    if session[0]:
        found.append(f"session_start failed: {session[1]}")
    if not any(status_in(answer) for answer in launches):
        found.append("client_launch never answered a status")
    if not instances:
        found.append("no instance of ours was written")
    return found


def environment_of(home, program, mods, runner):
    return {"VITAMINMCP_HOME": str(home), "VITAMINMCP_CLIENT_LAUNCH": "true",
            "VITAMINMCP_CLIENT_LAUNCHER": str(program), "VITAMINMCP_CLIENT_MOD_JARS": str(mods),
            "VITAMINMCP_RUNNER_JAR": str(runner)}


def keep(record, data, label):
    for log in sorted(data.glob("MultiMC-*.log")):
        shutil.copy(log, record.folder / f"{label}-{log.name}")
    newest = data / "MultiMC-0.log"
    if newest.is_file():
        for line in newest.read_text(encoding="utf-8", errors="replace").splitlines():
            if any(word in line for word in ("nstance", "Launch", "aunch", "Wizard", "ccount", "rror", "ritical",
                                             "Main window", "Received")):
                record.say(f"  log: {line[-300:]}")


def instances_of(record, data, label):
    folder = data / "instances"
    for path in sorted(folder.rglob("*")) if folder.is_dir() else []:
        record.say(f"  instance: {path.relative_to(folder).as_posix()}")
        if path.name in ("instance.cfg", "mmc-pack.json"):
            record.say(path.read_text(encoding="utf-8", errors="replace"))
    record.say(f"accounts.json after {label}: exists={(data / 'accounts.json').exists()}")


def socket_path_length(folder):
    return len(folder) + 1 + len("qtsingleapp-") + 40


def launches_in(log):
    return log.read_text(errors="replace").count('Task "LaunchController(') if log.is_file() else 0


def requests_of(program, probe, changed):
    environment = [part for name, value in changed.items() for part in ("--env", f"{name}={value}")]
    return {"the program": [str(program), "--launch", probe],
            "open -n --args": ["open", "-n", *environment, str(program.parents[2]), "--args", "--launch", probe]}


def said_by(command):
    return subprocess.run(command, capture_output=True, text=True).stdout.strip()


def temporary_folder_of(pid):
    found = [word for word in said_by(["ps", "eww", "-o", "command=", "-p", str(pid)]).split()
             if word.startswith("TMPDIR=")]
    return found[-1].split("=", 1)[1] if found else None


def mac_probe(record, program, data):
    log = data / "MultiMC-0.log"
    record.say("== which request reaches an open MultiMC on macOS; the limit of a socket path is 104 with its end")
    job = os.environ.get("TMPDIR", "")
    for name, value in (("the job", job), ("launchctl", said_by(["launchctl", "getenv", "TMPDIR"])),
                        ("getconf", said_by(["getconf", "DARWIN_USER_TEMP_DIR"]))):
        record.say(f"TMPDIR of {name}={value!r} canonical={os.path.realpath(value) if value else None!r} "
                   f"socket path length={socket_path_length(os.path.realpath(value)) if value else None}")
    for opened, changed in (("open MultiMC.app", {}), ("the program", {}), ("the program", {"TMPDIR": "/tmp"})):
        label = f"opened with {opened} {changed}"
        output = record.folder / f"mac-probe-{opened.split()[0]}{len(changed)}.log"
        log.unlink(missing_ok=True)
        if opened == "the program":
            with output.open("w") as said:
                subprocess.Popen([str(program)], cwd=data, stdin=subprocess.DEVNULL, stdout=said,
                                 stderr=subprocess.STDOUT, env={**os.environ, **changed})
        else:
            subprocess.run(["open", "--stdout", str(output), "--stderr", str(output), str(program.parents[2])])
        shown = until(120, lambda: main_window_shown(log))
        pids = running(program)
        folder = temporary_folder_of(pids[0]) if pids else None
        sockets = [path.name for path in Path(os.path.realpath(folder)).glob("qtsingleapp-*")
                   if path.is_socket()] if folder else []
        held = [line for pid in pids for line in said_by(["lsof", "-a", "-U", "-p", str(pid)]).splitlines()
                if "qtsingleapp" in line]
        refused = output.is_file() and "listen on local socket failed" in output.read_text(errors="replace")
        record.say(f"{label}: shown={shown} TMPDIR of the process={folder!r} sockets there={sockets} "
                   f"held by it={len(held)} listen failed={refused}")
        for way in ("the program", "open -n --args"):
            probe = f"vitaminmcp-probe-{secrets.token_hex(4)}"
            command = requests_of(program, probe, changed)[way]
            subprocess.run(command, cwd=data, env={**os.environ, **changed}, timeout=60,
                           stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            reached = until(30, lambda: log.is_file() and probe in log.read_text(errors="replace"))
            record.say(f"{label}: request with {way} reached the open MultiMC: {'yes' if reached else 'no'} "
                       f"processes={len(running(program))}")
        close(record, program)


def scenario(record, work, program, jar, agent, mods, runner, version, already_open):
    data = data_of(program, sys.platform)
    home = work / "home"
    server = Server(work, version, agent, home)
    mcp = None
    try:
        record.say(f"== {version}, MultiMC {'already open' if already_open else 'closed'}")
        shown = []
        if already_open:
            shown.append(open_plain(record, [program], data))
            picture(record, f"{version}-open-before")
        record.say(f"processes before: {running(program)}")
        launched = launches_in(data / "MultiMC-0.log")
        mcp = Mcp(jar, environment_of(home, program, mods, runner), record.folder / f"mcp-{version}.log")
        session = mcp.tool(record, "session_start", {"session": "lab", "mcpPort": server.agent_port})
        launches = []
        found = []
        opened = bool(running(program))
        for call in (1, 2):
            launches.append(mcp.tool(record, "client_launch", {"session": "lab"}))
            if call == 1:
                found += request_faults(MAC, opened, launches[0])
            elif not MAC and status_in(launches[-1]) == "not_taken":
                found.append(f"not_taken away from a Mac: {launches[-1][1]}")
            record.say(f"processes: {running(program)}")
            picture(record, f"{version}-call-{call}")
        if already_open:
            reached = launches_in(data / "MultiMC-0.log") > launched
            record.say(f"request reached the open MultiMC: {'yes' if reached else 'no'}")
            if MAC:
                found += quit_and_ask_again(record, mcp, program, data)
        keep(record, data, f"{version}-waiting")
        mcp.tool(record, "client_launch", {"session": "lab", "stop": True})
        record.say(f"processes after stop: {running(program)}")
        picture(record, f"{version}-after-stop")
        open_before = len(running(program))
        traces = launches_in(data / "MultiMC-0.log")
        launches.append(mcp.tool(record, "client_launch", {"session": "lab"}))
        found += request_faults(MAC, bool(open_before), launches[-1])
        traced = until(30, lambda: launches_in(data / "MultiMC-0.log") > traces)
        record.say(f"second request left a trace in the log: {'yes' if traced else 'no'}")
        handed_over = until(30, lambda: len(running(program)) == max(open_before, 1))
        record.say(f"processes after a second start: {running(program)} one-launcher-again={handed_over}")
        picture(record, f"{version}-second-start")
        mcp.tool(record, "client_launch", {"session": "lab", "stop": True})
        keep(record, data, f"{version}-end")
        instances_of(record, data, version)
        before_the_end = running(program)
        mcp.close()
        mcp = None
        lives = running(program)
        record.say(f"after the MCP server ended: MultiMC before={before_the_end} now={lives}")
        if before_the_end and not lives:
            found.append("MultiMC ended with the MCP server")
        close(record, program)
        gone = until(30, lambda: not leftovers(program))
        record.say(f"after MultiMC ended: left={leftovers(program)}")
        if not gone:
            found.append(f"something is left after MultiMC ended: {leftovers(program)}")
        return found + shortfalls(shown, session, launches, own_instances(data))
    finally:
        if mcp:
            mcp.close()
        close(record, program)
        server.stop()


def ends_at_once(record, work, program, jar, agent, mods, runner):
    data = data_of(program, sys.platform)
    home = work / "home"
    (data / "instances").mkdir(exist_ok=True)
    server = Server(work, "1.21.8", agent, home)
    mcp = None
    try:
        record.say("== MultiMC without Qt")
        missing_libraries(record, program)
        if open_plain(record, [program], data):
            record.say("MultiMC started all the same, so this is not the case that was to be recorded")
        close(record, program)
        mcp = Mcp(jar, environment_of(home, program, mods, runner), record.folder / "mcp-without-qt.log")
        session = mcp.tool(record, "session_start", {"session": "lab", "mcpPort": server.agent_port})
        answers = []
        for _ in (1, 2):
            answers.append(mcp.tool(record, "client_launch", {"session": "lab"}))
            record.say(f"processes: {running(program)}")
        mcp.tool(record, "client_launch", {"session": "lab", "stop": True})
        gone = until(30, lambda: not leftovers(program))
        record.say(f"after MultiMC ended: left={leftovers(program)}")
        found = [] if gone else [f"something is left after MultiMC ended: {leftovers(program)}"]
        if session[0]:
            return [*found, f"session_start failed: {session[1]}"]
        return found + cannot_run_faults(answers[0])
    finally:
        if mcp:
            mcp.close()
        close(record, program)
        server.stop()


def main():
    if os.environ.get("CI") != "true" or not os.environ.get("RUNNER_TEMP"):
        raise SystemExit("this starts MultiMC and opens windows; it runs on a CI runner only")
    arguments = [argument for argument in sys.argv[1:] if argument != "--without-qt"]
    work, jar, agent, mods, runner = (Path(argument).resolve() for argument in arguments[:5])
    record = Record(work / "record")
    program = fetch(record, work)
    data = data_of(program, sys.platform)
    data.mkdir(parents=True, exist_ok=True)
    java = trial.java(21)
    if WINDOWS:
        java = java.with_name("javaw.exe")
    written = settings_text(java, socket.gethostname())
    (data / "multimc.cfg").write_text(written, encoding="utf-8")
    record.say(f"program={program}\ndata={data}")
    found = []
    if "--without-qt" in sys.argv:
        found += ends_at_once(record, work, program, jar, agent, mods, runner)
    else:
        missing_libraries(record, program)
        if not open_plain(record, [program], data):
            found.append("first run: MultiMC did not show its main window")
        picture(record, "first-run")
        where_multimc_wrote(record, work, data, written)
        keep(record, data, "first-run")
        close(record, program)
        if MAC:
            try:
                mac_probe(record, program, data)
            except Exception as error:
                found.append(f"the probe of macOS broke off: {type(error).__name__}: {error}")
            close(record, program)
        for version, already_open in (("1.21.8", False), ("26.1.2", True)):
            try:
                found += [f"{version}: {shortfall}" for shortfall in
                          scenario(record, work, program, jar, agent, mods, runner, version, already_open)]
            except Exception as error:
                found.append(f"{version}: the recording broke off: {type(error).__name__}: {error}")
    for shortfall in found:
        record.say(f"not recorded: {shortfall}")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
