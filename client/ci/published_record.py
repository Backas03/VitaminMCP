import re

VERSION = "4.2.0"
MINECRAFT = "1.21.8"
MOD = f"vitaminmcp-client-mod-{MINECRAFT}.jar"
MODS = ["1.21.1", "1.21.3", "1.21.4", "1.21.5", "1.21.6", "1.21.7", "1.21.8", "1.21.11", "26.1.2"]
RUNNERS = {("linux", "x86_64"): "bot-runner-linux-x64", ("win32", "amd64"): "bot-runner-win-x64.exe",
           ("darwin", "arm64"): "bot-runner-darwin-arm64", ("darwin", "x86_64"): "bot-runner-darwin-x64"}
ASSETS = {"VitaminMCP.jar", "mcp-server.jar", "bot-runner-linux-arm64", "bot-runner-viewer-win-x64.tgz",
          *RUNNERS.values(), *(f"vitaminmcp-client-mod-{version}.jar" for version in MODS)}
BOT, NATIVE_BOT = "StrangerBot", "NativeBot"
MCP_PORT = 25585
SERVER_LINES = (
    r"\[VitaminMCP] No auth token was configured, so one was generated and written to config\.yml: ",
    rf"\[VitaminMCP] MCP endpoint listening on http://127\.0\.0\.1:{MCP_PORT}/mcp",
)
QUOTED = [
    "Fabric API is not needed",
    "Install Fabric Loader 0.20.1 or later",
    "beside `mcp-server.jar`",
    "the one `bot-runner-*` for your system",
    "**On Linux and macOS, make the runner executable**",
    "set `read-only: false` in\n`plugins/VitaminMCP/config.yml` and restart the server",
    "`control=true` in the mod's `config/vitaminmcp-client.properties`",
    "**On Linux, install Qt 5.** MultiMC ends at once without it.",
    "**On macOS, quit MultiMC** with Cmd+Q before the first start",
    "| `VITAMINMCP_CLIENT_LAUNCH` | `true`. Nothing else switches the tool on |",
    "| `VITAMINMCP_CLIENT_LAUNCHER` | the full path of your MultiMC program |",
    "`Contents/MacOS/MultiMC` inside `MultiMC.app`",
    '"args": ["-y", "vitaminmcp"]',
    "It makes the instance `VitaminMCP <minecraft version>` in MultiMC",
]
ASKS_FOR_A_LOOK = "Ask the person to look at MultiMC"

MULTIMC_BUILD = "5.0.4344"
_ARCHIVE = f"https://files.multimc.org/downloads/archive/{MULTIMC_BUILD}/MultiMC-{MULTIMC_BUILD}-"
MULTIMC = {
    "linux": (_ARCHIVE + "linux-x86_64-qt5.tar.gz",
              "4b1d371bd1bb396d4ec75c764ec2f8962e1b5ce918708260988d80f3beb36674"),
    "win32": (_ARCHIVE + "windows-x86-qt5.15.zip",
              "7c072961ce45ae619e5e77808c89c2c556360c242ea87ac56b71d5ecd205d390"),
    "darwin": (_ARCHIVE + "macos-x86_64-qt5.15.tar.gz",
               "e18c58937c085895b1713e49a78acd26300115b5f6e423ffa274de0b96deaa1c"),
}

NOT_LISTED = "launch: without VITAMINMCP_CLIENT_LAUNCH client_launch is not listed"
LISTED = "launch: with the variables of INSTALL.md client_launch is listed"
ANSWERS = "launch: client_launch answers waiting_for_launcher and sends the person to MultiMC"
MOD_IS_PINNED = "launch: the instance holds the client mod that the npm package pins"
MOD_IS_RELEASED = "launch: the instance holds the client mod of the release on GitHub"
CHANGED_MOD = "launch: a client mod that was changed is refused"
STARTING = "launch: the log of MultiMC shows our instance starting"
SHOWN = "launch: MultiMC showed its main window when it was opened by hand"


def control_is_off(settings, mod):
    lines = re.findall(r"(?m)^\s*control\s*=.*$", settings)
    return lines == (["control=false"] if mod == "4.0.0" else [])


def with_control_allowed(settings):
    kept = [line for line in settings.splitlines() if not re.match(r"\s*control\s*=", line)]
    return "\n".join([*kept, "control=true"]) + "\n"


def apt_packages(guide):
    found = re.search(r"sudo apt install ((?:libqt5[\w.-]+ ?)+)", guide)
    return found[1].split() if found else []


def answer_fault(failed, text, status, message):
    if failed:
        return f"client_launch was refused: {text}"
    if status != "waiting_for_launcher" or ASKS_FOR_A_LOOK not in message:
        return f"expected waiting_for_launcher and '{ASKS_FOR_A_LOOK}': {text}"
    return None


def shows_start(log, instance):
    return f'Instance "{instance}" launching' in log and ".vitaminmcp.invalid:" in log


def multimc_in(listed, root):
    itself = re.compile(re.escape(root) + r"/(bin/)?MultiMC( |$)")
    lines = [line.split(None, 1) for line in listed.splitlines()]
    return [int(line[0]) for line in lines if len(line) == 2 and itself.match(line[1])]


def not_published(github, npm):
    codes = {"the GitHub release": github, "the npm package": npm}
    missing = [name for name, code in codes.items() if code == "404"]
    if missing:
        return f"{VERSION} is not published yet: not found: {' and '.join(missing)}"
    unknown = [f"{name} answered {code}" for name, code in codes.items() if code != "200"]
    return f"it is not known whether {VERSION} is published: {', '.join(unknown)}" if unknown else None


def _connected(step):
    return [f"{step}: session_start needs no arguments", f"{step}: the bot runner is {VERSION} without a warning",
            f"{step}: server_info names the plugin"]


def _with_game(step):
    return [*_connected(step), f"{step}: the game is listed with the modWarning that its mod calls for",
            f"{step}: the mod is the one that was installed",
            f"{step}: mods/ has the mod of the release and nothing else of ours"]


def _server(name):
    return [f"{name}: plugins/ has the plugin of the release and no other",
            f"{name}: the agent is the plugin that was installed"]


def _files():
    return ["the release is public and complete", "the links to the latest release lead to it",
            *(f"{name} has the checksum of the release" for name in sorted(ASSETS)),
            "a jar that is not the one of the release is refused", "a test plugin inside a jar in a jar is found",
            *(f"{name} holds nothing of the test plugin" for name in sorted(ASSETS) if name.endswith(".jar")),
            "the viewer holds nothing of the test plugin", "Modrinth has one file for it",
            "the plugin of Modrinth is the plugin of GitHub", "npm pins the files of the release",
            "npm carries the bot runner and nothing of the test plugin",
            "npx -y vitaminmcp without a version runs it too", "the MCP registry names that package",
            "INSTALL.md at the tag says what this check follows"]


def _install(runner, game):
    return ["nothing of VitaminMCP is on this machine", "the checkout holds no jar",
            *(f"{name} has the checksum of the release"
              for name in ["VitaminMCP.jar", "mcp-server.jar", runner, *([MOD] if game else [])]),
            *(["the Fabric installer gave a loader that INSTALL.md accepts"] if game else [])]


def _play(game):
    names = [*_server("server-by-default"), *_server("server-for-bots"),
             *(f"the server prints the line of INSTALL.md: {sentence}" for sentence in SERVER_LINES),
             "config.yml has read-only: true by default",
             "jars: the MCP server is " + VERSION, *_connected("from the jars"),
             "from the jars: the only MCP server that runs is the one of the release",
             "from the jars: the only bot runner that runs is the published one",
             "jars: bot_spawn", f"from the jars: {NATIVE_BOT} joined"]
    if not game:
        return names
    return [*names,
            "npx: the MCP server is " + VERSION, "npx: the setup prompt of the README is there",
            "npx: client_launch is not listed when it was not switched on",
            *_with_game("by default"),
            "first-screenshot: client_inspect answers with a settled picture",
            "first-screenshot: it has the size it says", "first-screenshot: it has many colours",
            "first-screenshot: it shows the wall, the sky and the grass that the server has",
            "by default: the game's log has the line of INSTALL.md",
            "by default: the package that npx installed is the one of npm",
            "by default: the only MCP server that runs is the one of the release",
            "by default: the only bot runner that runs is the published one",
            "by default: control is refused", "the mod answers its own route",
            "GET /harness/state answers 404", "POST /harness/input answers 404", "POST /harness/quit answers 404",
            "vitaminmcp-client.properties does not allow control by default",
            *_with_game("with control"),
            "with control: the game has settled again", "npx: client_act",
            "with control: what client_act typed is in the server's console",
            "with control: the block that client_act broke is gone on the server",
            "with control: a picture afterwards", "npx: bot_spawn", f"npx: {BOT} joined"]


def _prepare_launch():
    return ["nothing of VitaminMCP is on this machine", "VitaminMCP.jar has the checksum of the release",
            f"{MOD} has the checksum of the release", "INSTALL.md names what MultiMC needs on Linux"]


def _launch():
    return [*_server("server-by-default"), *_server("server-for-launch"),
            "config.yml has read-only: true by default", SHOWN,
            "npx-plain: the MCP server is " + VERSION, NOT_LISTED,
            "npx-launch: the MCP server is " + VERSION, LISTED, *_connected("launch"),
            ANSWERS, MOD_IS_PINNED, MOD_IS_RELEASED, CHANGED_MOD, STARTING]


def required(command, runner=None, game=False):
    return {"files": _files, "install": lambda: _install(runner, game), "play": lambda: _play(game),
            "prepare-launch": _prepare_launch, "launch": _launch}[command]()


def problems(names, results):
    found = [name for name, result in results.items() if not result["passed"]]
    found += [f"did not run: {name}" for name in names if name not in results]
    found += [f"not in the list of the checks: {name}" for name, result in results.items()
              if result["passed"] and name not in names]
    return found
