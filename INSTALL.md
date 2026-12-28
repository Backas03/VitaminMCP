# Installing VitaminMCP

The short version is in the [README](README.md#setup). This is the long one: every client,
every setting that matters, and how to reach a server that is not on this machine.

Two halves, and neither is useful alone: an **MCP server on your machine**, which your client
launches, and the **agent plugin on the Minecraft server**, which is where everything worth asking
about happens.

A third part is optional: a Fabric mod for [your own Minecraft client](#5-attach-to-your-own-minecraft-client-if-you-want-screenshots),
for screenshots of what a player really sees. If you use MultiMC, your assistant can
[start that client for you](#6-let-your-assistant-start-the-game-if-you-use-multimc).

## 1. Connect your MCP client

The MCP server is plain stdio: **any client that can launch `npx -y vitaminmcp` works** — Claude
Code, Cursor, Codex, Gemini CLI, Windsurf, Claude Desktop, VS Code. This is the one configuration
every client expresses in its own file:

```json
{
  "mcpServers": {
    "vitaminmcp": {
      "command": "npx",
      "args": ["-y", "vitaminmcp"]
    }
  }
}
```

**Claude Code** has a shortcut: the plugin brings the MCP server *and* the working knowledge of how
to drive it, as a skill that loads itself when a question calls for it. Type these into the Claude
Code prompt (they are Claude Code commands, not shell commands):

```text
/plugin marketplace add Backas03/VitaminMCP
/plugin install vitaminmcp@vitaminmcp
```

Everywhere else, register the server where that client keeps its MCP configuration:

| Client | Where |
|---|---|
| **Claude Code** (without the plugin) | `claude mcp add vitaminmcp -- npx -y vitaminmcp` in a shell, or the JSON above in the project's `.mcp.json` |
| **Cursor** | the JSON above in `.cursor/mcp.json` (project) or `~/.cursor/mcp.json` (global) |
| **Codex CLI** | `codex mcp add vitaminmcp -- npx -y vitaminmcp`, or in `~/.codex/config.toml`: `[mcp_servers.vitaminmcp]` with `command = "npx"`, `args = ["-y", "vitaminmcp"]` |
| **Gemini CLI** | `gemini mcp add vitaminmcp npx -y vitaminmcp`, or the JSON above in `~/.gemini/settings.json` |
| **Windsurf** | the JSON above in `~/.codeium/windsurf/mcp_config.json` |
| **Claude Desktop** | the JSON above in `claude_desktop_config.json` |
| **VS Code** | `.vscode/mcp.json`, under a `"servers"` key instead of `"mcpServers"` |
| anything else | wherever that client takes a stdio MCP server; the command is always `npx -y vitaminmcp` |

Every tool works the same in every client. What only Claude Code gets is the plugin's *skill* — the
written testing playbook. Other clients still receive the operating knowledge that matters at call
time: `session_start` returns the agent's full tool definitions, and the tool descriptions carry
their own warnings.

That is the whole client side. Nothing to download by hand and no path to get right: the
[`vitaminmcp`](https://www.npmjs.com/package/vitaminmcp) package fetches the jars it needs on first
run, into `~/.vitaminmcp/jars/<version>/`, each checked against a SHA-256 pinned into the package
when it was published.

`mcp-server.jar` is two megabytes and is waited for. With Node installed, the source runner is used
directly and no runner asset is downloaded. Without Node, the launcher selects the native runner
asset for the current platform, and every supported platform has one.

By default, `mcp-server` speaks stdio. It has no port and no token: it is a child process of the
client, so the trust relationship already exists. Only the agent side crosses a network, which is
why only the agent side authenticates. For clients that keep many projects loaded, the shared mode
below keeps one local MCP process instead.

> Needs **Node 18.17+** for `npx`, and **Java 21** to run the jars. No npm, or nothing to download
> with? [Install from the jars](#installing-from-the-jars-instead).

### One shared process for many client sessions

Some clients launch every configured stdio server once per loaded project. On Windows, install one
shared service instead. The command downloads a checksum-pinned WinSW wrapper, installs this exact
npm package under `C:\ProgramData\VitaminMCP`, grants its service-specific Windows identity access
to `~/.vitaminmcp`, and verifies the MCP endpoint before it returns:

```powershell
npx -y vitaminmcp service install
```

Windows asks for administrator approval once. It does not ask for or store your account password.
The installer works in the background after that approval and prints what it did, or why it
stopped, in the terminal you started it from. Re-running the command updates the installed package.
Inspect or remove it with `service status` or `service uninstall`; uninstalling keeps Microsoft
account and agent handshake data under `~/.vitaminmcp`.

`C:\ProgramData\VitaminMCP` is created for administrators and the service only, and the service
logs under it need an elevated shell to read. If a folder of that name already exists and the
installer did not create it, the install refuses rather than run a service out of it.

Then point each client at the shared endpoint instead of giving it a command. For Codex:

```toml
[mcp_servers.vitaminmcp]
url = "http://127.0.0.1:25584/mcp"
startup_timeout_sec = 60
```

No Codex hook or per-project launcher is needed. Restart the client once after replacing its stdio
entry with the URL.

On systems without Windows services, have the platform's service manager or another supervisor own
the same foreground process:

```bash
npx -y vitaminmcp --http 25584
```

The shared server binds only to `127.0.0.1`. Each MCP client receives an isolated session, so its
Minecraft connections and bots cannot be addressed by another client. Bot runners still start
only after `session_start`; merely loading another project adds no JVM or runner process.

**The shared endpoint has no token of its own.** Stdio needs none because the server is a child of
the client that started it; a loopback port has no such owner. Anything on the machine that can
open `127.0.0.1:25584` — every program, under every Windows or Unix account — can call
`session_start` with the agent handshakes in `~/.vitaminmcp` and spawn bots with the Microsoft
accounts stored there. On a computer only you use that is the access your own programs already
have. On one shared with other accounts it hands them your server's console, so keep to stdio
there.

A session nobody has called for six hours is closed and its bots disconnect, so a client that
exited without ending its session does not hold them forever. A client that comes back after that
starts a new session and calls `session_start` again.

This mode is opt-in. The stdio configuration above remains the portable default for clients that
already manage child-process lifetimes correctly.

#### Client tools on a shared server

The tools for [your own Minecraft client](#5-attach-to-your-own-minecraft-client-if-you-want-screenshots)
are left out of a shared server: everyone who can call it could look at your screen. That
covers `client_inspect`, `client_act`, the `clients` list of `session_start` and the scenario
steps that need the game. Set this in the environment of the server process, and restart it, to
have them there too:

```bash
VITAMINMCP_CLIENT_TOOLS=true npx -y vitaminmcp --http 25584
```

In PowerShell:

```powershell
$env:VITAMINMCP_CLIENT_TOOLS = "true"
npx -y vitaminmcp --http 25584
```

Only `true` counts. With `control=true` in the mod, every program and every account on this
computer can then control your game as well. `client_launch`, the tool that
[starts the game](#6-let-your-assistant-start-the-game-if-you-use-multimc), is never on a shared server.

**The Windows service cannot have the client tools.** `service install` has no option for this variable,
and the service runs under an account of its own, which cannot read the folder where the mod leaves
its port and token. Use stdio, or start the server yourself as above. If the service is installed, it
has port 25584, so give yours another one.

## 2. Install the plugin on the server

Ask, and the agent does it. The MCP server publishes a `setup` prompt that walks the agent through
this step — it checks the server is Paper 1.21+, puts the jar in `plugins/`, restarts, and
connects. Clients surface MCP prompts under their own names, built from the name the *server* was
registered under. In Claude Code:

```text
/mcp__plugin_vitaminmcp_vitaminmcp__setup    # installed as the plugin
/mcp__vitaminmcp__setup                      # added with claude mcp add vitaminmcp
```

`/mcp` lists what yours is actually called. In a client that lists prompts elsewhere (or not at
all), just ask in plain words:

> **Prompt:** Set up VitaminMCP on my Minecraft server at ~/servers/test and connect to it.

By hand instead:

**Download `VitaminMCP.jar`** from
[Releases](https://github.com/Backas03/VitaminMCP/releases/latest) into the server's
`plugins/` — an ordinary Bukkit/Paper plugin, no server flags and no java agent to attach — and
start the server.

```
[VitaminMCP] No auth token was configured, so one was generated and written to config.yml: kQ8s...
[VitaminMCP] MCP endpoint listening on http://127.0.0.1:25585/mcp
```

**You do not need to copy that token.** A client on the same machine reads it from the agent's own
handshake. Copy it only for a client somewhere else.

That is the minimum install. Every other setting is documented in
[config.yml](agent/agent-mcp/src/main/resources/config.yml), alongside why each default is what it
is. Three defaults to know before you change anything:

- **`read-only: true` is the default.** State-changing tools like `command_exec` are not exposed at
  all — a default install cannot alter the server even with a valid token. Turn it off only when
  you need to.
- **The endpoint never opens unauthenticated.** An empty `auth-token` is filled in with a generated
  one rather than waved through, and if it cannot be written the plugin still refuses to start
  What was never negotiable is that a token exists; making you fetch one out of a crash log was not
  part of it.
- **Moving `bind-address` off loopback makes TLS mandatory.** The token grants console access, and
  over plain HTTP it crosses the network in the clear where anything on the path can read it. So
  that combination is a refusal to start, not a warning. Satisfy it with either `tls.enabled` (the
  agent serves HTTPS itself) or `tls.terminated-upstream` (a proxy in front terminates it). The
  agent will not generate a self-signed certificate for you — convenient, but it would teach every
  client to skip verification.

## 3. Server setup, if you want bots

Skip this section if you only need the agent.

Bot joins and actions change server state, so first set `read-only: false` in
`plugins/VitaminMCP/config.yml` and restart the server.

Offline authentication is the default. It is convenient for an isolated test server and reuses
the same deterministic UUID when the bot name is reused:

```properties
# server.properties
online-mode=false
```
> **Never expose an offline-mode server to the internet.** This is a test-harness configuration,
> not a production one. No BungeeCord setting is required for normal Node logins.

Reusing a bot name reuses its deterministic offline UUID. Set BungeeCord forwarding explicitly only
for a test that passes `clientIp` and needs a spoofed address or UUID.

To keep `online-mode=true`, use a dedicated Microsoft account instead:

```json
bot_spawn {"name":"RealProfileName", "auth":"microsoft", "account":"qa-primary"}
```

The first call returns a Microsoft device-login URL and code. Complete the login, then repeat the
same call. `account` is a local cache key and defaults to `name`; cached tokens live under
`~/.vitaminmcp/accounts`, or `VITAMINMCP_ACCOUNTS_DIR` if set before the MCP server starts. The
authenticated Java profile name must match `name`. `clientIp` forwarding is offline-only.

`move_to` walks to its destination by default, using the same client-side physics loop that sends
the movement packets between the two points. That means plugins listening for pressure plates and
movement events observe the route. A path that cannot be found fails with `No path exists`; a path
that does not arrive before `timeoutMillis` fails with `did not arrive ... within ...`.

For setup steps that only need a bot at a coordinate, use `"mode":"teleport"`. This retains the
legacy one-position-packet behaviour and is still fast, but it does not fire the events that a
walking player would have caused.

Walking does not dig through or place blocks. The pathfinder is intentionally configured for
ordinary traversal so a test wall remains a test wall.

## 4. Connect

Just ask. These are prompts — copy one and fill in your own values.

**A server on this machine**

> **Prompt:** Connect to the Minecraft server on this machine, then tell me the server version and
> which plugins are loaded.

**Behind an SSH tunnel** — say which local ports the tunnel forwards

> **Prompt:** The test server is tunnelled to this machine — Minecraft on localhost:10000, the agent
> on localhost:25685. Token is `kQ8s…`. Connect and confirm it is alive.

Or keep the token out of the conversation and point at a file instead — the agent reads it and
passes it to `session_start`:

> **Prompt:** The test server is tunnelled to this machine — Minecraft on localhost:10000, the agent
> on localhost:25685. The token is in `~/.secrets/vitaminmcp-token`. Connect and confirm it is
> alive.

For a token that never appears in a prompt at all, set `VITAMINMCP_TOKEN` in the MCP server's
environment (an `"env"` block next to `"command"` in the client configuration) — `session_start`
falls back to it whenever no `token` argument is given.

**Remote, over TLS** — paste the block the agent printed at startup

> **Prompt:** Connect using this: host 203.0.113.10, mcpPort 25585, tls true, token `YLwNyFij…`,
> fingerprint `sha256:ffb61d8f…f163`. Minecraft is on 25565.

Or with the token in a file rather than in the conversation:

> **Prompt:** Connect using this: host 203.0.113.10, mcpPort 25585, tls true, fingerprint
> `sha256:ffb61d8f…f163`, token in `~/.secrets/vitaminmcp-token`. Minecraft is on 25565.

**For anything not on this machine, include the port numbers and the token.** Without them the
agent has to guess at defaults, and a wrong guess surfaces as a rejected token rather than a wrong
address — the same failure whichever detail was missing.

### What the agent calls: `session_start`

```text
session_start
```

No arguments. The agent writes its host, both ports and its token to
`~/.vitaminmcp/agents/<port>.properties` while it runs, and `session_start` reads them — so for a
server on this machine there is nothing to pass and nothing to look up. A successful connection
returns the server version, TPS and plugin list, the agent's real tool definitions, and the current
session roster. A session whose runner process has exited stays in that roster, marked
`agent only: bots unavailable`, until you call `session_reset` for it.

Pass what differs, and only that. A server somewhere else needs `host` and `token`, because a token
minted on this machine says nothing about a server on another one and is not sent there:

```json
{
  "host": "203.0.113.10",
  "token": "auth-token from config.yml",
  "tls": "true",
  "tlsFingerprint": "sha256:ffb61d8f...f163"
}
```

**A proxied network is several servers.** Open one session per backend — they coexist, and starting
one never disturbs another, which matters because closing a session disconnects its bots. `port` is
the proxy's in every session; what tells them apart is `mcpPort`, the agent inside each backend.
With more than one agent running locally that is also what picks between them, and omitting it is
an error naming them rather than a guess.

```jsonc
session_start {"session": "lobby",    "mcpPort": 25585, "port": 25577, "minecraftProtocol": 772}
session_start {"session": "survival", "mcpPort": 25586, "port": 25577, "minecraftProtocol": 772}
bot_spawn     {"session": "lobby", "name": "Tester1"}
```

Normally omit `minecraftProtocol`. Set it to the backend's numeric protocol only when a proxy's
server-list ping advertises the protocol from the request instead of the backend's protocol.

Every other tool takes `session`. Omit it and it resolves only while one session is open; with
several it is an error naming them, rather than a guess about which server you meant. The full
walkthrough is in [docs/usage.md](docs/usage.md).

## 5. Attach to your own Minecraft client, if you want screenshots

Skip this section if bots and the agent are enough.

A bot receives what the server sends, but it draws nothing. To see a resource pack GUI, a custom
font or a HUD the way a player does, the MCP server attaches to a Minecraft Java client that you
start yourself. That takes a Fabric mod in the game. The game has to run on the same computer, and
under the same user, as the MCP server. If you use MultiMC, [step 6](#6-let-your-assistant-start-the-game-if-you-use-multimc)
can do the installing and the starting for you.

### Install the mod

**If you play through MultiMC or Prism Launcher**, do step 1, then what the table below the steps says,
then step 4.

1. **Check that there is a jar for your Minecraft version** in
   [the list](docs/reference.md#real-client-versions). Each jar runs on exactly one version.
2. **Install Fabric Loader 0.20.1 or later** for that version with the
   [Fabric installer](https://fabricmc.net/use/installer/). Fabric API is not needed.
3. **Download `vitaminmcp-client-mod-<minecraft version>.jar`** from
   [Releases](https://github.com/Backas03/VitaminMCP/releases/latest) into the `mods/` folder of
   the game folder. Unless your launcher profile names another, the game folder is
   `%APPDATA%\.minecraft` on Windows, `~/.minecraft` on Linux and
   `~/Library/Application Support/minecraft` on macOS.
4. **Start the game** with the Fabric profile, or start your MultiMC or Prism Launcher instance.

**With MultiMC or Prism Launcher**, this takes the place of steps 2 and 3:

| | MultiMC | Prism Launcher |
|---|---|---|
| Open the instance's settings | **Edit Instance** | **Edit...** |
| Install Fabric Loader 0.20.1 or later, without Fabric API | page **Version**, **Install Fabric** | page **Version**, **Install Loader**, then Fabric |
| Download `vitaminmcp-client-mod-<minecraft version>.jar` from [Releases](https://github.com/Backas03/VitaminMCP/releases/latest) into the `mods/` folder | page **Loader mods**, **View Folder** opens it | page **Mods**, **View Folder** opens it |
| Java: 21 for Minecraft 1.21.x, 25 for 26.1.2 | install it yourself. Then tick **Java installation** on the page **Settings**, tab **Java**, and choose it there | downloaded for you if **Auto-download Mojang Java** is ticked in the launcher's own **Settings**, page **Java**. That box starts empty if you had already set a Java path: tick **Auto-detect Java version** first and then the box, or install Java yourself |
| Game folder, inside the instance's folder | `.minecraft` | `minecraft` |

**Every instance has its own game folder.** Where this section says `mods/`, `config/`, `logs/` or
"the game folder", it means the one of the instance you play, not the one named in step 3. The button
**Open .minecraft** on the page **Version** opens it in both launchers.

The mod is running when `logs/latest.log` in the game folder has this line:

```text
Control server listening on 127.0.0.1:51234
```

The port is a different one every time. There is nothing to copy: the mod leaves the port and a
new token in `~/.vitaminmcp/clients/`, readable only by your user, and the MCP server reads them
there. If you set `VITAMINMCP_HOME` for one of the two, set it for both.

### Take the first screenshot

Join your server in the game, then ask. A server on this computer is allowed already. **So is every
server behind an SSH tunnel, because it counts as this computer too.** If you use tunnels,
[choose the ports](#choose-which-servers-it-may-see) before you join.

> **Prompt:** Connect to the Minecraft server on this machine, then show me a screenshot of my
> Minecraft client.

The agent calls `session_start`, which lists the running games under `clients`, and then
`client_inspect`, which returns the picture. While the game is being used, the edges of its window
glow orange, and for 20 seconds after. The title of the window also shows `[VitaminMCP]`, until 60
seconds after the last request. The glow is never in the pictures the agent gets. You cannot switch it
off, and a recording or stream of the window shows it.

The agent can also take a picture at another resolution. Your window keeps its size but stands still
while that picture is drawn, usually for a moment. It takes about 5 seconds if the screen keeps changing,
and longer on a computer that draws very slowly. Your clicks in an open window do nothing until it is
over, and in an inventory or chest neither do your keys, except Esc and typing in a text field.

**The pause menu no longer opens by itself when you switch to another window**, for as long as the game
is on an allowed server. Otherwise the menu would be in the picture. Esc still opens it, and your game
settings are not changed.

What else can be read, and how to use it in a scenario, is in
[docs/usage.md](docs/usage.md#b-3-looking-through-a-real-client).

### What it may do by default

| | Default |
|---|---|
| Screen, HUD, game log, resource pack status | readable, on allowed servers only |
| Allowed servers | `localhost`, `127.0.0.1` and `[::1]`, on every port. **That includes every server you join through an SSH tunnel or a proxy on this computer, a production server too** |
| Title screen, server list, singleplayer | never readable |
| Keys, clicks, typing, turning the player | off |
| Connections to the mod | from this computer only, with the token |

**If you use a tunnel, name the ports before you join through it.** Set
`allowed-servers=localhost:25565`, with the port of your test server, as described next. Every other
port is then out of reach.

Any program that runs as your user can read that token, as it can read your other files.

**Never start the game with `-Dvitaminmcp.client.harness=true`.** That option is for the tests of this
project. With it, any program that runs as your user can press keys in the game and close it, on any
server, even with `control=false`. Look for it if you copied JVM arguments from somewhere.

### Choose which servers it may see

The mod writes `config/vitaminmcp-client.properties` in the game folder on its first start. List the
servers in `allowed-servers`:

```properties
allowed-servers=localhost:25565,test.example.com:25565
```

- Entries are `host` or `host:port`, separated by commas. Without a port, every port of that host
  is allowed.
- The mod compares the address the game is really connected to, not the name typed in the server
  list. On a proxied network that is the address of the proxy.
- **A server reached through a tunnel looks like `localhost`.** To keep it out, the three default
  entries have to go: replace them with the ports you do want, as in the example above.
- A changed file counts from the next request on. The game does not have to be restarted.
- **No server at all is allowed** if the file cannot be read, if `allowed-servers` is missing or has a
  malformed entry, or if `control` is anything but `true` or `false`. `logs/latest.log` says why.

### Let it control the game

Reading needs nothing more than the steps above. Pressing keys and clicking needs both of these:

1. The line `control=true` in the mod's `config/vitaminmcp-client.properties`. Add it if there is no
   such line. A game that the assistant started
   [has a switch of its own](#let-it-control-a-started-game).
2. `read-only: false` in the agent's `plugins/VitaminMCP/config.yml`, and a server restart. **This
   opens more than the game**: `command_exec`, which runs any command as the console, and the bots.

The agent also has to confirm that the player in the game is on its server, or is just joining it.

Both are for you to change. No VitaminMCP tool can do it, and the refusals tell the model to ask you.
**That is a request and not a lock**: an assistant that may edit files on this computer can edit the
mod's file as well.

**Read this before you set `control=true`:**

- **The model acts as you.** It has every right your account has on that server, operator rights
  included. Use a test account.
- **Control works on every server in `allowed-servers`.** A production server behind an SSH tunnel
  looks like `localhost`. Write the port, as in `localhost:25565`.
- **The model can accept a server's resource pack or rules for you**, also in the window that opens
  while you are joining. The game remembers the answer about packs for that entry of your server list and
  does not ask again, also after `control=false`. To undo it, edit the entry and set
  **Server Resource Packs** to **Prompt**. If you joined without an entry, add the address to the list
  first. Rules that were accepted for good are asked again when you delete the entry and add it anew.
  Through the address of a pack, a server can make this computer send requests to addresses inside your
  network.
- **Text can mislead the model.** The server and other players write what appears in chat, menus,
  signs and item names, and the model reads it.
- **Passwords can come back on screen.** A `/login` password you typed stays in the chat input
  history, and can appear in a screenshot again.
- **Esc stops it, if the game window has the focus.** Press it during control or within 5 seconds
  after. Control is then refused for 60 seconds. Esc at any other time does what it always does.
- **`control=false` stops it too,** within about 1.5 seconds, also in the middle of a run.
- **If the MCP server is killed, a run that has started can go on for up to 90 seconds.**
- **Two games on the same account can be mixed up.** If `session_start` was given the wrong game
  address, the other game may be the one that is controlled. Keep one game open.
- **On a server in offline mode, anyone who can reach it can join with your name.** Its agent then
  confirms a player who is not you. Open the session for the server the game is really on.
- **A bot with the name of your player cannot always be told from you.** A session that had one
  refuses control. A bot started by another program, or by another caller of a shared
  `--http` server, is not noticed. Give bots other names.
- **On a shared `--http` server, everyone on this computer can control the game** once the client
  tools are [switched on there](#client-tools-on-a-shared-server). If a caller disappears without
  ending its session, its scenario runs to the end.
- **Set `control=false` again when you are done.**

While control is held, the orange glow at the edges of the window is stronger and pulses, and the title
shows `[VitaminMCP in control, Esc to stop]`. While steps are running, your own keyboard and mouse are
ignored, except Esc. The game then uses a clipboard of its own, and it does not open links or files.
Between two steps of a scenario the glow and the title stay, but your input reaches the game again. Keep
your hands off until the glow stops pulsing and the title changes, or press Esc.

### When attaching is refused

The answer starts with one of these words, followed by the reason:

| Answer | What to do |
|---|---|
| `no_client: No Minecraft client with the VitaminMCP mod is running` | Start the game with Fabric and the mod installed, and look for the line above in `logs/latest.log`. The game and the MCP server have to run as the same user, with the same `VITAMINMCP_HOME`, and not across a WSL, container or Flatpak boundary. The Flatpak version of Prism Launcher has no access to `~/.vitaminmcp` by default: use another version of the launcher. With MultiMC, your assistant can [start the game](#6-let-your-assistant-start-the-game-if-you-use-multimc) once you switch that on |
| `no_client: No client answered properly` | `Not usable` names the game and the reason. A game that is still loading answers a little later. If it keeps failing, restart the game |
| `no_client: No client is on ...` | Join the server that `session_start` connected to. The title screen and singleplayer give this answer too |
| `no_client: The game could not connect to a server` | Check that the server is running, and join again |
| `ambiguous_client` | Several games or sessions fit. Name one: `clients` in the answer lists them |
| `server_not_allowed` | Add the server to `allowed-servers`. To find the address to add, see [below](#find-the-address-to-allow) |
| `wire_mismatch` | The mod and the MCP server are too far apart, or the mod is too old for what was asked. The answer says which one to update |
| `not_rendering` | The window is minimized. Restore it; it may stay behind other windows |
| `control_disabled` | Set `control=true`, after reading the list above. For a game that the assistant started, see [step 6](#let-it-control-a-started-game) |
| `read_only` | Set `read-only: false` in the agent's config and restart the server |
| `not_paired` | The agent does not confirm that your player is on its server, or a bot had the same name. The answer says which. After a bot with your name, call `session_start` again for that session. If the game is still joining, the agent looks for your login in the server's log; when it is not there, click the window yourself |
| `cancelled` | The answer says why. After Esc, control is refused for 60 seconds. If the game changed servers or left the world, there is no such wait: check where the player is and ask again |

If the client tools are missing altogether, the MCP server is older than 4.0.0 or it is
[a shared server](#client-tools-on-a-shared-server).

#### Find the address to allow

No answer contains the address, because the mod keeps it to itself. It writes the address to the game's
own log, but only when it is asked for that game by name. So name the game once:

> **Prompt:** Call `client_inspect` with the `client` that is marked `allowed: false`.

The answer is `server_not_allowed` again, and `logs/latest.log` in the game folder now has the line to
follow:

```text
Refused a request. To let VitaminMCP see this server, add 203.0.113.10:25565 to allowed-servers in ...
```

This is for a server that is not on the list. If the answer gives another reason, there is no address to
add, so follow the answer: a proxy mod relays the connection, a host name in `allowed-servers` could not
be looked up, or the file could not be read.

### Update and remove

Take the mod and the MCP server from the same release. `npx -y vitaminmcp` always runs the newest
release, but the mod stays as you installed it: after a release, download the jar again, replace the
old one in `mods/` and restart the game. When the game moves to another Minecraft version, take the
jar for that version.

When the two are of different releases, `session_start` says so: the game's entry in `clients` has a
`modWarning` with both releases and what to update. An older mod keeps working for everything it
knows. A tool or an option it does not know is refused with `wire_mismatch`, never left out without a
word. A game on a server that is not allowed gets no warning.

To remove it, delete the jar from `mods/`. `config/vitaminmcp-client.properties` in the game folder
and the screenshots in `~/.vitaminmcp/shots/` can be deleted as well.

## 6. Let your assistant start the game, if you use MultiMC

Skip this section if you start the game yourself. Step 5 is all you need then.

With the tool `client_launch`, the model asks **your own MultiMC** to start a real game, and the game
joins the server of an open session. The model then looks at it with `client_inspect`, as in step 5.
You install no mod: VitaminMCP makes an instance of its own in MultiMC, with Fabric and the mod in
it. **The tool is off until you switch it on.**

What it works with:

| | |
|---|---|
| Launcher | MultiMC only, not Prism Launcher or the official launcher |
| Server | one that runs on this computer now and is joined directly. Not one on another machine, behind a proxy or through an SSH tunnel |
| Account | the default account of MultiMC. The model cannot choose another |
| Games | one at a time for each user of this computer |
| Minecraft | the server versions listed [here](docs/reference.md#starting-the-game-with-multimc) |
| MCP server | the one your client starts over stdio. Not a shared `--http` server, and not the Windows service |
| Your rights | an ordinary user, [not an administrator](#not-as-administrator) |

For everything else, start the game yourself and attach as in step 5.

### Get MultiMC ready

VitaminMCP never signs you in and installs no Java. Do this once:

1. **On Linux, install Qt 5.** MultiMC ends at once without it. On Debian and Ubuntu:

   ```bash
   sudo apt install libqt5core5a libqt5gui5 libqt5widgets5 libqt5network5 libqt5xml5 libqt5svg5 libqt5dbus5
   ```

   [MultiMC's page](https://multimc.org/) names the packages of other distributions.
2. **Start MultiMC and sign in** with an account that owns Minecraft. The accounts menu is at the top
   right, and **Manage Accounts** in it adds one.
3. **Choose the default account**: click it in the same menu, so that it is ticked. Every game starts
   with this account.
4. **Install Java**: 21 for Minecraft 1.21.x, 25 for 26.1.x. Choose it in MultiMC under **Settings**,
   page **Java**, **Java path**. If your own instances need another Java, leave that setting alone. After
   the first attempt below, the new instance is there: choose the Java in that one only, as in the
   [table of step 5](#install-the-mod).
5. **On macOS, quit MultiMC** with Cmd+Q before the first start, and again whenever the model asks you to.
   Closing its window may not be enough. On Windows and Linux it may stay open.

The server needs the VitaminMCP plugin of release 4.0.0 or later, with two settings in
`plugins/VitaminMCP/config.yml`:

- `read-only: false`, and a server restart. A player who joins changes the server: join events,
  first-join rewards, saved player data. **This opens more than the game**: `command_exec`, which runs
  any command as the console, and the bots.
- `local-handshake: true`, which is the default.

### Read this before you switch it on

- **The model can start the game at any time** while a session is open. VitaminMCP does not ask you each
  time.
- **The window of the game may take the focus** from what you are doing. What you type then goes to the
  game.
- **The game plays as you**, with the default account of MultiMC. If that worries you, make a test
  account the default.
- **The server learns the name and UUID of that account.** The server's plugins and log have them, and
  so do the answers the model reads.
- **The limits in this section bind only a model that uses nothing but the tools.** VitaminMCP does not
  open the file in which MultiMC keeps your accounts. An assistant that may run commands or edit files on
  this computer can read and change that file, the settings of this section and everything in
  `~/.vitaminmcp`.
- **A started game accepts the server's resource pack without asking you.** Through the address of a
  pack, a server can make this computer send requests to addresses inside your network. The same is
  true in step 5 for any server you allow and whose pack you accept.
- **If you are playing on that server with the same account, you stay.** The new game is turned away
  before it joins. If you join while the started game is on the server, the server puts the started game
  out.
- **The mod is checked before it is put in place, not again when the game reads it.** A program that
  runs as your user could change it in between. The game, its libraries and Java are for MultiMC to
  check.

### Not as administrator

**`client_launch` starts nothing with administrator rights**, because the game and its mods would get
them too. The answer is `launch_failed`. That happens

- when your MCP client was started as administrator. Start it normally.
- when `MultiMC.exe` is set to run as administrator. Turn that off in the properties of the file.
- on Windows with User Account Control (UAC) turned off, and in the built-in Administrator account.
- as root on Linux and macOS.

There is no switch for this. A game that you start yourself still works there, as in step 5.

### Switch it on

Set these variables in the environment of the MCP server, and restart your MCP client:

| Variable | Value |
|---|---|
| `VITAMINMCP_CLIENT_LAUNCH` | `true`. Nothing else switches the tool on |
| `VITAMINMCP_CLIENT_LAUNCHER` | the full path of your MultiMC program |
| `VITAMINMCP_CLIENT_LAUNCHER_DATA` | only if `multimc.cfg` is not beside the program, or on macOS not in `MultiMC.app/Data`: the full path of the folder that has it |
| `VITAMINMCP_CLIENT_CONTROL` | only if the model may press keys: `true`. [Read this first](#let-it-control-a-started-game) |
| `VITAMINMCP_CLIENT_MOD_JARS` | only if the MCP server does not run through `npx`, or cannot reach github.com: the full path of a folder with the `vitaminmcp-client-mod-<minecraft version>.jar` files of the same release. These are not checked against a checksum |

The program is a different file on every system. Write the whole path, without `~`:

| | Program |
|---|---|
| Windows | `MultiMC.exe` in the folder you unpacked |
| macOS | `Contents/MacOS/MultiMC` inside `MultiMC.app` |
| Linux | the file `MultiMC` at the top of the folder you unpacked, not the one in its `bin/`. MultiMC's Linux packages unpack to `.local/share/multimc` in your home folder |

The program and MultiMC's folders have to be on a disk of this computer. A network drive is refused.

**Windows**

```json
{
  "mcpServers": {
    "vitaminmcp": {
      "command": "npx",
      "args": ["-y", "vitaminmcp"],
      "env": {
        "VITAMINMCP_CLIENT_LAUNCH": "true",
        "VITAMINMCP_CLIENT_LAUNCHER": "C:\\Games\\MultiMC\\MultiMC.exe"
      }
    }
  }
}
```

**macOS**

```json
{
  "mcpServers": {
    "vitaminmcp": {
      "command": "npx",
      "args": ["-y", "vitaminmcp"],
      "env": {
        "VITAMINMCP_CLIENT_LAUNCH": "true",
        "VITAMINMCP_CLIENT_LAUNCHER": "/Applications/MultiMC.app/Contents/MacOS/MultiMC"
      }
    }
  }
}
```

**Linux**

```json
{
  "mcpServers": {
    "vitaminmcp": {
      "command": "npx",
      "args": ["-y", "vitaminmcp"],
      "env": {
        "VITAMINMCP_CLIENT_LAUNCH": "true",
        "VITAMINMCP_CLIENT_LAUNCHER": "/home/alex/MultiMC/MultiMC"
      }
    }
  }
}
```

In JSON, a backslash is written twice. `C:/Games/MultiMC/MultiMC.exe` works on Windows too. A path with
spaces stays as it is inside the quotes.

**Claude Code without the plugin**, in a shell. If `vitaminmcp` is registered already, remove it first
with `claude mcp remove vitaminmcp`:

```bash
claude mcp add vitaminmcp -e VITAMINMCP_CLIENT_LAUNCH=true -e "VITAMINMCP_CLIENT_LAUNCHER=C:/Games/MultiMC/MultiMC.exe" -- npx -y vitaminmcp
```

**Claude Code with the plugin**: the plugin brings its own entry, so put the variables into the `env`
of `~/.claude/settings.json`, beside what is there. This switches the tool on in every project:

```json
{
  "env": {
    "VITAMINMCP_CLIENT_LAUNCH": "true",
    "VITAMINMCP_CLIENT_LAUNCHER": "C:/Games/MultiMC/MultiMC.exe"
  }
}
```

**Codex CLI**, in `~/.codex/config.toml`:

```toml
[mcp_servers.vitaminmcp.env]
VITAMINMCP_CLIENT_LAUNCH = "true"
VITAMINMCP_CLIENT_LAUNCHER = 'C:\Games\MultiMC\MultiMC.exe'
```

**On Linux, the MCP server has to know your display.** Some clients, Codex among them, do not pass it on,
and MultiMC cannot open a window then. In Codex, add this line under `[mcp_servers.vitaminmcp]`, above the
`env` table:

```toml
env_vars = ["DISPLAY", "WAYLAND_DISPLAY", "XAUTHORITY", "XDG_RUNTIME_DIR"]
```

In another client that does not pass them on, write those of the four that you have into `env`, with their
values. `echo "$DISPLAY"` in a terminal on your desktop shows the first one. They can change when you log
in again.

### Start the first game

> **Prompt:** Connect to the Minecraft server on this machine, start my Minecraft client on it and show
> me a screenshot.

1. VitaminMCP downloads the client mod of its own release from GitHub, and checks it against the
   checksum in the npm package.
2. It makes the instance `VitaminMCP <minecraft version>` in MultiMC, for the version of your server.
3. MultiMC opens. On Windows and Linux it may be open already. It downloads the game and starts it. The
   first start of each version takes the longest.
4. The window of the game opens, the game joins the server, and the model gets the first screenshot.

**MultiMC may need a click from you**: a first setup window, a new sign-in, an update. From the
first answer on, the model is told to send you to MultiMC, and not to click there itself. After 60 seconds
the answer names the common reasons. After 15 minutes the start fails. If MultiMC is still downloading
then, let it finish and ask again.

**On macOS, a MultiMC that is open already does not take the request.** The answer is `not_taken`, and the
model asks you to quit MultiMC. If it is still at work or asks you to sign in, finish that first. Then
press Cmd+Q in it and ask for the start again.

A game that appears after a failed start ends by itself, unless the mod in it is turned off. Such a game
joins no server. Close it yourself.

What the model sees while it waits is in
[docs/usage.md](docs/usage.md#starting-the-game--client_launch).

### How a started game ends

- **It closes with the MCP server that started it**, so also when you close or restart your MCP client.
- The model closes it when you ask. MultiMC stays open, and you stay signed in there.
- You can close it at any time. After that, after a crash, and after Esc during control, **no new
  game starts for 60 seconds**, and the model is told to ask you first.
- When it leaves the server, it does not join again by itself. It never connects to another server,
  not even when the server sends it there.

### Let it control a started game

Without `VITAMINMCP_CLIENT_CONTROL=true`, the model can only look. With it, `client_act` works in every
game the tool starts: it presses keys, clicks and types with every right of your account on that
server. **[The warnings of step 5](#let-it-control-the-game) hold here too**, Esc included.

- In a started game this variable takes the place of `control=true` in the mod's file. In a game that
  you start yourself, the mod's file decides as before.
- **`control=false` in the mod's file of any `VitaminMCP` instance turns control off in every started
  game**, whatever its version. The file is `minecraft/config/vitaminmcp-client.properties` in the
  folder of the instance. The line counts from the next start, and within about 1.5 seconds in the
  instance that is running. If you delete that instance, the line goes with it, and control is no longer
  turned off.

### When a start is refused

The answer starts with one of these words, followed by the reason:

| Answer | What to do |
|---|---|
| `read_only` | Set `read-only: false` in the plugin's config and restart the server. The same answer comes when the plugin does not answer: check that the server is running. To look without changing the server, start the game yourself |
| `server_not_local` | The server of the session has to run on this computer, and under the same user, and you have to connect to it directly. One in Docker or in WSL does not count. If it was restarted, call `session_start` again. `local-handshake` must be `true` |
| `agent_outdated` | Update the plugin on the server to 4.0.0 or later and restart the server |
| `version_not_supported` | No client mod can join a server of this version. See [the list](docs/reference.md#starting-the-game-with-multimc) |
| `player_online` | The account, or a game with the mod, is on that server already. Use the game that is open, or leave the server first |
| `busy` | A game is open, still closing, or started by another MCP client. Close it, or wait a few seconds |
| `person_stopped` | You pressed Esc, or the last game ended without VitaminMCP ending it. The answer says how long to wait. Only you decide whether to go on |
| `launcher_not_found` | `VITAMINMCP_CLIENT_LAUNCHER` is missing, is not a full path, names no program, or is on a network drive. Or there is no `multimc.cfg`: start MultiMC once, or set `VITAMINMCP_CLIENT_LAUNCHER_DATA` |
| `instance_changed` | The instance no longer fits. The answer says what changed. Undo it, or delete the instance and let VitaminMCP make a new one |
| `instance_not_ours` | A folder with the name of the instance is there, but VitaminMCP did not make it, or something in it leads elsewhere. Rename or remove it |
| `mod_jar_mismatch` | The mod in `VITAMINMCP_CLIENT_MOD_JARS`, or the jar in `VITAMINMCP_SERVER_JAR`, is of another release, or the folder cannot be read |
| `download_failed` | Check that this computer reaches github.com. If the MCP server does not run through `npx`, set `VITAMINMCP_CLIENT_MOD_JARS` |
| `checksum_mismatch` | The downloaded mod is not the released file, and was thrown away. Do not take the mod from anywhere else |
| `game_exited` | You closed the game, or it crashed. The log in MultiMC says more |
| `launch_failed` | The answer says why: administrator rights, on Linux [no display](#switch-it-on), no game from MultiMC within 15 minutes, or no answer from the mod in the game within 2 minutes. In the last case, close that game yourself. **If MultiMC ended with an error**, start it by hand, do what it asks, quit it and ask again. On Linux, start it in a terminal to see which library is missing: [Qt 5](#get-multimc-ready) may not be installed. The same answer comes when you close the sign-in window of MultiMC |

If `client_launch` is missing altogether, it is not switched on in the environment of this MCP server, the
MCP server is a shared `--http` one, or it is older than 4.1.0.

### The instance in MultiMC, and how to remove it

There is one instance for each Minecraft version, named `VitaminMCP <minecraft version>`. Its folder is
`vitaminmcp-<minecraft version>-fabric-0.20.1`, and the game folder in it is `minecraft`. VitaminMCP
changes nothing else in MultiMC. The instance starts with 2048 MB of memory and the sound off.

- **Change it as you like**: memory, Java, sound, more mods. Your changes stay. Only the Minecraft
  version has to stay the same, and Fabric Loader must not be removed or go below 0.20.1.
- **VitaminMCP replaces only its own mod in it**, at every start. There is nothing to update by hand.
- **You can start the instance yourself.** That is an ordinary game, as in step 5, and it stays open
  when the MCP server ends. Close it before the model is to start one.
- **To remove it**, close the game, select the instance in MultiMC and choose **Delete**. The next
  `client_launch` makes a new one, so take the variables out as well if you want none. The downloaded
  mods are in `~/.vitaminmcp/jars/<release>/`, and `~/.vitaminmcp/client-launch/` can be deleted when
  no started game is open.
- A folder there whose name starts with `vitaminmcp-` and ends in `.tmp` is left from a call that was cut
  off. You can delete it.

## Installing from the jars instead

`npx` is a convenience, not a requirement. The files are attached to every
[release](https://github.com/Backas03/VitaminMCP/releases/latest), and **each goes somewhere
different:**

| File | Where | What |
|---|---|---|
| `VitaminMCP.jar` | the server's `plugins/` | the agent — an ordinary Bukkit/Paper plugin |
| `mcp-server.jar` | anywhere (remember the path) | your MCP client launches it |
| the one `bot-runner-*` for your system | beside `mcp-server.jar` | `mcp-server` launches it as a child process, to run the bots |
| `vitaminmcp-client-mod-<minecraft version>.jar` | the `mods/` folder of your game | optional: the mod from [step 5](#5-attach-to-your-own-minecraft-client-if-you-want-screenshots) |

You need only one runner. Keep its name, and put no second one there:

| Your system | Runner |
|---|---|
| Windows x64 | `bot-runner-win-x64.exe` |
| Linux x64 | `bot-runner-linux-x64` |
| Linux arm64 | `bot-runner-linux-arm64` |
| macOS, Intel | `bot-runner-darwin-x64` |
| macOS, Apple Silicon | `bot-runner-darwin-arm64` |

**On Linux and macOS, make the runner executable** after the download, in the folder it is in and with the
name of yours. Without that, bots fail with `Permission denied`:

```bash
chmod +x bot-runner-linux-x64
```

To build the two jars yourself instead:

```bash
./gradlew dist
```

They are in `build/dist/` then. This builds no runner. Put the one from the release beside
`mcp-server.jar`, or use the Node runner of the source: run `npm ci` in `bot/bot-runner-node/`, and set
`VITAMINMCP_RUNNER_JAR` to the full path of the `runner.mjs` there. It needs the other files in that folder,
so do not copy it out.

Either way, point the client at the jar rather than at the package — same registration as step 1,
different command:

```json
{
  "mcpServers": {
    "vitaminmcp": {
      "command": "java",
      "args": ["-jar", "/absolute/path/mcp-server.jar"]
    }
  }
}
```

Or in Claude Code: `claude mcp add vitaminmcp -- java -jar /absolute/path/mcp-server.jar`.

The server runs the bot runner beside `mcp-server.jar`. To use one kept elsewhere, set
`VITAMINMCP_RUNNER_JAR` to the Node script or native runner in the server's `env` block, or in the
environment you start an `--http` server with. A `session_start` call cannot choose a runner: one that
names any other file is refused.

**One Node runner, every supported version.** It follows the Minecraft version the agent reports,
checked against a server-list ping, and selects the matching mineflayer data, so the same source
runner works on 1.21 through 26.1. A proxy that echoes the ping request's protocol needs nothing
extra; `session_start.minecraftProtocol` is only an override. On a server newer than the runner
supports (26.2 and 26.3 today) the session opens for the agent tools alone and says why.

---

## A server on another machine

Two ways: forward the ports over SSH, or expose the agent with TLS. If you already have SSH to the
box, the tunnel is less work and exposes nothing.

### Over an SSH tunnel

Leave the agent on its loopback default and forward both ports:

```bash
ssh -L 25585:127.0.0.1:25585 -L 25565:127.0.0.1:25565 user@your-server
```

Then connect as if everything were local — `host: "127.0.0.1"`, no `tls`, no `tlsFingerprint`. The
agent sees a loopback connection because, from its side, that is what it is. Nothing on the server
is published to the network, and the token never crosses it in the clear: SSH is the transport
security that TLS would otherwise have to provide.

Forward **both** ports. `mcpPort` is how tools reach the agent, and `port` is where bots connect —
forwarding only the first gives you a working `server_info` and a `bot_spawn` that cannot connect.

> **Pick local ports that are actually free.** `ssh -L` binds the local side, and if something on
> your machine already holds that port, the tunnel does not take it — your requests reach the other
> program instead. The failure that produces is misleading: a different VitaminMCP agent answering
> on 25585 rejects your token, so it reads as a wrong token rather than a wrong destination. When
> in doubt map to a distinct local port (`-L 25685:127.0.0.1:25585`) and pass that as `mcpPort`.

### Exposing the agent with TLS

Once `bind-address` leaves loopback the agent will not start without TLS. Set up a certificate and
start it, and **the agent prints everything needed to connect**:

```
[VitaminMCP] MCP endpoint listening on https://203.0.113.10:25585/mcp
[VitaminMCP] Connect with session_start:
  "host": "203.0.113.10", "mcpPort": 25585, "tls": "true",
  "token": "YLwNyFij...",
  "tlsFingerprint": "sha256:ffb61d8f...f163"
```

Paste it and you are done. **A self-signed certificate still requires installing nothing on the
client** — `tlsFingerprint` pins that one certificate. No exporting, no copying, no truststore.

With a real certificate (Let's Encrypt and friends), drop `tlsFingerprint` and verification
proceeds normally.
