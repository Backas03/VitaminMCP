# VitaminMCP design notes

Design decisions and their reasons, for an MCP server plus protocol-bot test harness aimed at
Minecraft plugin automation.

This document holds the **why**. How to build and test is in `CONTRIBUTING.md`.

---

## 1. The problem this project solves

There are two goals, and they are not equally important.

1. **Automated plugin testing** — verify plugin behaviour from a real player's point of view,
   multiplayer scenarios included, by attaching several bots.
2. **Server observability** — expose logs, event history and exceptions over MCP so an LLM can query
   them directly. Useful for debugging production servers, not just test environments.

The second looks like a component of the first, but **its standalone value may be greater.** Drop
one plugin into a development server and "look at why it died last night" starts working. So the
agent plugin is designed from the start to stand on its own.

---

## 2. Driving the client: why not an NMS fake player

Injecting a fake `ServerPlayer` and a fake `Connection` inside the server looks simpler at a glance.
It is not adopted.

- `ServerPlayer` and `Connection` signatures change per version, so maintenance cost never stops
- A fake connection does not actually put packets on the wire. The login flow, inventory GUI
  synchronisation and plugin message channels all drop out of verification
- It misses exactly the areas where bugs concentrate: packet round-trips, and the state a client
  actually observes

Instead we use **bots that connect over the real protocol**. They take the real path from login
through packets, and the world state a bot observes *is* "what the player sees", which makes the
meaning of a test unambiguous.

The bot implementation is Node.js with mineflayer, minecraft-data and mineflayer-pathfinder. The
Java MCP side communicates with it only through the version-neutral runner protocol.

### Limits (know them going in)

Resource packs and client rendering cannot be verified with a bot. Only that the relevant packet was
sent. What a player sees is read from a real client instead (§17), which comes beside the bots and
does not replace them. Shaders are out of scope for both.

---

## 3. Handling online mode

A server with `online-mode=true` will not accept an arbitrary bot, because of session verification.
Three layers of response.

### 3.1 Default strategy — offline player identity, forwarding opt-in

Plugin logic barely depends on online mode. Only four things actually differ.

| | online-mode=true | online-mode=false |
|---|---|---|
| Source of the UUID | issued by Mojang | MD5 of `OfflinePlayer:<name>` |
| textures property | signed by Mojang | absent |
| Connection encryption | on | off |
| Chat signing (1.19+) | can be enforced | absent |

For ordinary tests, the Node bot connects normally with `online-mode=false`. Reusing the same bot
name gives the same deterministic offline UUID, so a test does not need proxy forwarding merely to
keep a bot identity stable.

When a test specifically needs an arbitrary UUID, skin properties or a spoofed client address, it
opts into the forwarding handshake by passing `clientIp` and enabling BungeeCord parsing on that
test server.

Put the backend on `online-mode=false` with `settings.bungeecord: true` in `spigot.yml`, and
appending the following to the handshake packet's server address field is enough to inject an
arbitrary premium UUID and signed skin properties:

```
<host>\0<clientIP>\0<uuid>\0<properties-json>
```

It reproduces a premium environment without authenticating. Because the UUID can be fixed,
permission and LuckPerms tests become reproducible.

In an environment using Velocity modern forwarding there is an HMAC signature as well, but a test
environment holds the secret, so the same approach works.

### 3.2 When online mode itself is under test — our own Yggdrasil

Running `authlib-injector` with `Drasl` (a Yggdrasil-compatible API server) lets the server keep
`online-mode=true` and authenticate normally with self-issued accounts. Encryption, session
verification and profile signing all genuinely run, so things like chat signing get verified too.

**Careful**: launcher, client, server and bot must **all point at the same Yggdrasil API.** One
mismatch and authentication fails.

This path is introduced when it becomes necessary. It is out of the initial scope.

### 3.3 Real accounts — final smoke only

Mineflayer uses Microsoft device-code authentication for `online-mode=true` smoke tests. The first
spawn returns the URL and code while authentication continues in the runner; retrying the spawn
after sign-in reuses the private local token cache. The tool never accepts a password or access
token. Account cost and automation-flag risk still make this a dedicated-account, final-staging
path rather than the default for a large test matrix.

---

## 4. Supporting every version — per-version code (revised 2026-07-30)

> **Revised.** The original design inserted a ViaProxy translation layer. Raising the floor to
> 1.21.8 removed its premise, so it is dropped. The original argument is preserved in §4.3.

### 4.1 Why Via was removed

Via's value was "the bot knows one protocol, and Via upstream carries the rest". That calculation
holds when the supported range is wide, like 1.13 through latest.

With the floor at 1.21.8 the real matrix became a narrow band: **1.21.8 through latest.** There is
almost no protocol difference across it — 1.21.7 and 1.21.8, for instance, **share protocol number
772**. Putting a translation layer over a range with nothing to translate buys nothing and takes on
all of §4.3's risk.

### 4.2 What we do instead

**Write and maintain per-version code where versions actually differ.** Branch only at the points
where the protocol genuinely diverges; where it does not, one implementation covers the range.

- The bot asks the server for its protocol and selects the matching minecraft-data entry
- Servers are started natively (§15)
- When a version really diverges, that is when a branch gets written. No abstracting in advance

The `bot-via` module was left empty at the time of this revision and has since been removed
entirely. If a real demand for versions below the floor appears, Via gets re-examined then — and at
that point the cost of lowering the floor (§5.4) has to be counted too.

### 4.4 Historical: Java runner and per-protocol backends (retired in Stage 9)

> Everything in this section is the superseded Java/MCProtocolLib design. It is retained only to
> explain the migration and the decisions that led to the Node runner.

> **Revised.** §4.2 originally shipped one `bot-runner-<protocol>` **jar** per protocol, each its
> own process. The processes were right; the jars were not.

Two things went wrong with a jar per protocol.

- **The caller had to pick one.** `session_start` looked for a runner beside the server jar and
  refused to guess when it found more than one — correct, and unusable the moment a second protocol
  existed. Nothing in the install knew which one the server spoke.
- **The runner source was copied per version.** 1620 lines of it, most of which is not
  protocol-specific at all: bookkeeping of which bots exist, the scoreboard, the container, the line
  protocol's own switch statement.

What replaced it is **one `bot-runner.jar` carrying a backend per protocol as an embedded
resource.** At startup it pings the server — a status handshake needs no protocol library and has
not changed since 1.7 — reads the protocol out of the reply, and loads that backend in a
parent-last class loader.

**The isolation is unchanged in strength.** Two MCProtocolLib builds cannot share a *class path*,
because every build occupies the same package names. They can share a *process*: a class loader is
what separates them, and only one backend is ever loaded per process because a process serves one
server. The child process remains, and it is still the crash boundary and still the cleanup.

**Two boundaries, deliberately different.** The process boundary stays the text line protocol —
it has to be serialized anyway, and killing the process is what guarantees no protocol state
survives a `session_reset`. The class loader boundary is a Java interface, `bot.spi.BotBackend`,
because there is nothing to serialize and a type contract buys three things text cannot: the
dispatch stops being per-version and is compiled once, a backend that misses a command does not
compile, and the escaping question at that seam disappears.

**The SPI names no protocol library type.** That is not a restriction to design around — the line
protocol already carries every command as text, which proves a library-free signature exists for
each. A test asserts it, because the failure it prevents is a runtime linkage error rather than a
compile one.

**Backends share source and override by file.** `bot/backends/shared` is not a module: it has no
build of its own and is compiled *into* each backend, against that backend's library. A version
that differs drops its own copy of the file that differs, at the same path. Measured across 1.21 to
1.21.8, what actually differs is five small files — `PlayerSync`, `SessionFactory`, `EntitySync`,
`ItemText`, `BlockUse` — and 1.21.5 onward needs none of them.

An interface with a subclass per version would work too, inside a library band. It is not used
because it requires deciding the seams in advance and materialising every seam in every backend,
including the ones where nothing differs; under file override a backend that differs nowhere is an
empty directory. Promote a seam to a base class when two backends have actually diverged at the
same point — that is §4.2 applied one level down.

### 4.3 The original argument (preserved)

Via translation is not lossless. It can mask packet-level bugs specific to an old version, or
introduce problems that were not there. So even the original design assumed "the two or three
versions we actually guarantee get double-checked natively". Now that **the entire range is
native**, that risk disappears wholesale — the largest side benefit of dropping Via.

---

## 5. Supported floor: 1.21+ (third revision 2026-08-01)

> **Revision history.**
> 1. Originally **1.13**. The judgement was that flattening (the `Material` enum and `ItemStack`
>    data handling) is the real boundary, which is still true in itself. But **a live startup showed
>    that the JVM constraint bites first** (§5.1).
> 2. → **1.18**. Dropped to Java 17 bytecode, giving up 1.13–1.17.
> 3. → **1.21.8**. See §5.2.
> 4. → **1.21** (current). See §5.6.

### 5.6 Why it went back down to 1.21

Bot backends for protocols 767 to 771 brought the matrix down to 1.21.1, and the agent passed on
every one of them — but only *empirically*. Compiled against `paper-api:1.21.8`, nothing stopped a
call to API those older servers do not have; the first sign would have been a `NoSuchMethodError`
on somebody's server.

Lowering `FLOOR` is what turns that into a compile error, which is what §5.4 said the mechanism was
for. It cost nothing in bytecode — 1.21 is already Java 21, so `release` stays 21 — and it found
exactly one offender: `ItemMeta.getCustomModelDataComponent()`, which is 1.21.4 API. That now goes
through reflection like `getTPS` beside it, so one jar still covers the range and still reports the
field on the versions that have it.

**The floor is where the agent is verified, not where the bots stop.** Below 1.21 the cost is §5.4's
table again, and nothing has asked for it.

### 5.1 Why 1.13 was impossible

A plugin jar loads into whatever JVM the server chose. Required JVM per Minecraft version:

| Server version | Required JVM |
|---|---|
| 1.13 – 1.16.5 | Java 8+ |
| 1.17 | Java 16+ |
| 1.18 – 1.20.4 | Java 17+ |
| 1.20.5 – 1.21.11 | Java 21+ |
| 26.1+ | Java 25+ |

Put an agent compiled with Java 21 into Paper 1.13.2 and it dies like this:

```
UnsupportedClassVersionError: VitaminMcpPlugin has been compiled by a more recent
version of the Java Runtime (class file version 65.0), this version of the Java
Runtime only recognizes class file versions up to 55.0
```

So **Java 21 and a 1.13 floor were never compatible.** One of three had to be chosen:

1. Drop to Java 8/11 bytecode and keep 1.13 — giving up records, pattern matching and switch
   expressions entirely
2. Drop to Java 17 and floor at 1.18 — keeping records and instanceof patterns, giving up only Java
   21 switch patterns
3. Keep Java 21 — the floor rises to 1.20.5

The reasoning is the same one that picked 1.13 in the first place — cost against benefit:

- This agent barely touches `Material` or `ItemStack`. It reads event class names, player names and
  block coordinates. **The flattening argument that justified a 1.13 floor hardly applies to this
  module.**
- 1.13–1.17 servers are rare in practice and getting rarer
- Option 1's cost (stripping records from every module) is out of proportion to what it buys

### 5.2 Why 1.21.8 and not 1.18

Right after dropping to 1.18, it turned out the actual target in production is 1.21.8. The floor
follows.

Since 1.20.5 requires Java 21, **raising the floor to 1.21.8 removes the `--release 17`
constraint.** Everything given up in the move to Java 17 (switch pattern matching, record patterns)
comes straight back. So this revision trades supported range for the removal of a code constraint.

The cost of giving up 1.18–1.20.4 is zero unless there is a plan to use that range. If a plan
appears, go back to `--release 17` — all that is lost then is Java 21 syntax, and the place to
revert is the single `vitaminmcp.server-jvm-target`.

### 5.3 Consequences

- The `agent-legacy` adapter module is unnecessary in its entirety
- A single jar works across the whole supported range on the Bukkit/Paper API alone
- `io.papermc.paper:paper-api` compiles against the floor (1.21 since §5.6) — API added later is
  simply not on the classpath, so it cannot be used by accident
- Servers below 1.21.7 are out of scope
- `agent-*` and `contract` state `--release 21` **explicitly**. It currently equals the toolchain
  value but means something different: the toolchain is what we compile with, `release` is what the
  server can load. If the toolchain moves to 25, the agent stays loadable
- The remaining modules (bot, orchestrator, testkit, mcp-server) run on our JVM and are unaffected

### 5.4 To lower the floor again

Everything floor-related derives from **one place — `FLOOR` in
`build-logic/.../SupportedVersions.kt`.** The `paper-api` coordinate, `plugin.yml`'s `api-version`
and the `--release` value all come from it.

```kotlin
const val FLOOR = "1.21"   // the only line to change
```

The MC↔Java table is encoded, so **an impossible combination is rejected by the build.** Set
`FLOOR = "1.13.2"` and it derives `release 8`, then fails compilation with
`records are not supported in -source 8`. That combination used to build quietly and explode at
server startup with `UnsupportedClassVersionError`.

So the real cost of lowering the floor is only **removing syntax that Java version lacks**, and the
build says exactly how much of it there is.

| Floor | Derived release | What must go |
|---|---|---|
| 1.20.5+ | 21 | (nothing) |
| 1.18 – 1.20.4 | 17 | switch pattern matching, record patterns |
| 1.17 | 16 | the above plus sealed |
| 1.13 – 1.16.5 | 8 | **all records**, var, instanceof patterns — effectively a rewrite |

### 5.5 The remaining trap — what breaks on newer versions is not compilation

Raising the floor does not help: **forward compatibility still has to be maintained by hand.** The
canonical case is 1.21's `InventoryView`, which changed from an abstract class to an interface. A
direct call compiled against the older shape is frozen as `invokevirtual` and throws
`IncompatibleClassChangeError` on the newer version. The compiler catches nothing.

That is why `EventDetails` in `agent-core` calls only `PlayerEvent`, `BlockEvent` and `EntityEvent`
directly and routes the rest through reflection. Do not relax this because the floor went up.

**Measured (2026-07-29, Paper 1.21.8).** The inventory path was exercised for real — in a session
opening and clicking chests and crafting tables, `InventoryOpenEvent`, `InventoryClickEvent` and
`InventoryCloseEvent` all resolved their player correctly, with zero `IncompatibleClassChangeError`.
Those three call `getWhoClicked` / `getPlayer` reflectively, which is why the `InventoryView` change
does not reach them. The same code written as direct calls would have broken here.

---

## 6. Module structure

```
build-logic/         convention plugins
contract/            MCP tool schemas + DTOs. Pure Java, zero dependencies
agent/
  agent-core/        capture engine, state queries (Bukkit API)
  agent-mcp/         MCP server (the JDK's built-in HttpServer)
bot/
  bot-core/          runner handle, line protocol, handshake, server ping, and the
                     process boundary. No protocol library
  bot/bot-runner-node/ Node runner source and optional native SEA build
orchestrator/        native server startup / world reset / version matrix, and starting the
                     person's client (§17.5)
testkit/             scenario runner, wait_for, assertions
mcp-server/          tool exposure + assembly (entry point)
client/
  client-mod/        Fabric mod for the player's own client. A Gradle build of its own (§17.2)
```

### Why a monorepo

Bot, plugin and MCP share the same DTOs. Splitting the repository would create a permanent cost of
keeping the contract in sync.

### Dependency direction

```
mcp-server  → testkit → {bot-core, orchestrator, contract}
bot-core    → contract
agent-mcp   → agent-core → contract
```

The essential point is that **`mcp-server` does not compile against `agent-*`**. The agent is only
injected into a server as a jar at runtime, and the sole thing joining the two is `contract`. Hold
this and the agent can be split across versions without disturbing the modules above.

### shadow / relocate

`agent-*` runs as a plugin inside the server, so Netty, Jackson and Guava collide with the server
itself and with other plugins. **Relocate every dependency.** Netty especially — the server is using
it, and a missed relocation produces a crash that is hard to trace back.

---

## 7. The agent plugin as an MCP server

The agent **speaks MCP directly** rather than a bespoke RPC protocol. Two usage modes fall out
naturally.

- **Standalone mode** — install one plugin on a development or production server and let Claude
  connect directly. Almost no barrier to entry
- **Matrix mode** — the orchestrator bundles several servers' MCP endpoints behind tool namespaces
  and exposes them as one

### Transport

**The JDK's built-in `com.sun.net.httpserver`.** Bringing in Javalin or Undertow would grow the
relocation surface and bloat the jar. MCP streamable HTTP is fine on the built-in server, and with
zero dependencies the risk of collision disappears.

---

## 8. Event capture — volume is the biggest risk

This is where the design succeeds or fails.

`PlayerMoveEvent` fires around 20 times a second per player; `BlockPhysicsEvent` can fire thousands
of times per tick. Naively exposing `get_events()` **burns the context window immediately and leaves
the LLM useless.**

### Principles

1. **Capture everything, query from a whitelist.** High-frequency events (Move, BlockPhysics,
   ChunkLoad, entity movement) sit on a default-excluded list and come back only when explicitly
   requested
2. **Give the aggregate first.** Show counts by type via `events_summary`, then steer toward
   querying only the types that matter. This two-step structure is the core of it
3. **Nail a response token budget into the tool itself.** 200 records / 25KB by default (configurable), plus cursor
   pagination
4. **Ring buffer plus asynchronous serialization.** The MONITOR listener builds only a lightweight
   record and pushes it onto a lock-free queue; a separate thread serializes. Building JSON on the
   main thread kills TPS
5. **Expose a drop counter.** On ring buffer overflow the response must carry the drop count, or the
   LLM cannot tell that the data was truncated

### Implementing catch-all

Bukkit has no "subscribe to all events" API. The standard approach is scanning
`org.bukkit.event.Event` subclasses with ClassGraph and calling `registerEvent` dynamically.

- Register at `EventPriority.MONITOR` — observing the outcome after other plugins have handled it
- `ignoreCancelled = false` — **cancelled events matter most for debugging**

### Floods no list foresees (2026-11-22)

The high-frequency list has been wrong every time it met a new kind of server: once idle, once with
a player connected, and then on a production network where `HopperInventorySearchEvent` fired for
every hopper on every tick. There it was thousands a second, the buffer turned over in under a
minute, and the `PlayerInteractEvent` someone was looking for was gone before they asked. Adding
that one name fixed that server and no other.

So each event type is also capped per second: past `event-rate-limit` (200 by default) the rest of
that second is counted rather than kept, and `events_summary` says how many under `rateLimited`.
The cap only applies to events with no player involved. What testers look for is a player doing
something, and a busy server can have more legitimate `PlayerInteractEvent`s a second than any flat
cap would allow. The floods are world ticking: hoppers, mobs taking damage, plugins moving entities
every tick. Types in `reinstate-types` are exempt too, since an operator who named one asked for
it.

---

## 9. Log collection — no file tailing

Paper uses Log4j2. **Attaching a custom Appender** delivers level, logger name and throwable already
structured. The quality gap against regex-parsing a file is large.

### Exception grouping

Stack traces are stored separately; a list query returns only the first line and a stack hash. The
same exception repeating hundreds of times is common, so **folding it into `this exception ×342,
first seen at`** is what turns out to be most useful in practice.

The full stack trace is returned only on explicit request.

---

## 10. The MCP tool list

The current tools and their parameters live where they cannot drift: the code
(`AgentTools.listTools()`, `SessionTools.listTools()`) and [usage.md](usage.md). An earlier
revision of this section duplicated the signatures here and they went stale immediately — this
document keeps only the rules that shaped them.

### Design rules

- **No micro tools.** Dozens of fine-grained tools make an LLM worse, not better. Solve it with a
  parameter, and consider extending an existing tool before adding one
- **Never build `logs_tail(n)`.** Pattern search always beats "the last N lines", and a tail only
  consumes context
- **Put cursors in from the beginning.** `events_since(cursor)` / `logs_since(cursor)`. Adding them
  later means tearing everything apart

---

## 11. How bot scenarios are expressed

An `eval(js)` strategy is not available in Java. Of the two options, **the declarative action
sequence comes first.**

### Adopted: a declarative JSON DSL

```json
[
  {"action": "move_to", "x": 10, "y": 64, "z": 20},
  {"action": "click_slot", "slot": 3},
  {"wait_for": {"type": "inventory_contains", "item": "DIAMOND"}}
]
```

Easy for an LLM to generate, and on failure it shows plainly which step stopped.

### Escape hatch: a script engine

Embed Groovy or GraalJS in the bot context and handle only the complicated cases as scripts.

**Not included from the start.** It gets introduced once real cases that the declarative DSL cannot
cover have accumulated.

### A click is aimed (2026-11-22)

A server cannot see a crosshair, so a plugin that needs to know what was clicked works it out from
where the player is looking. CraftEngine does this for furniture: the hitbox is an `interaction`
entity it sends only to clients, and a click on it counts only when a ray from the player's eyes
along their look meets that hitbox. A bot that clicked without turning was ignored without a word.
So `use_entity` and `attack_entity` turn the bot to the target and let that turn reach the server
before the click goes out. They also choose only among entities a crosshair can stop on. Display
entities, dropped items and markers are passed through by a real client, and a furniture's visual
`item_display` sits at exactly the point a caller names, so the nearest entity there was usually
the one thing no player could ever click.

`use_block` clicks the middle of the face it names, not the middle of the block. Vanilla accepts
either, but the click point is data a plugin can read. CraftEngine places ground furniture at the
click's height, so a click at the block's centre put the furniture half inside the ground, and its
obstruction check refused it.

`drop_item` presses the drop key rather than throwing the stack out of the inventory screen. The
two fire different events, and a plugin that blocks inventory clicks would block the second, which
no player pressing Q ever meets. The server never confirms a drop, so the runner waits to see the
item appear in the world or come back to the hand, and says which.

---

## 12. Determinism — tick synchronisation

Bot actions are asynchronous and the server runs at 20 TPS. Writing on top of `sleep(500)` produces
flaky tests.

- Put an **"advance N ticks, then respond" barrier** in the agent plugin
- Force every assertion through `wait_for(predicate, timeout)`
- Do not offer a fixed wait (sleep) in the scenario DSL — offer it and it will be used

---

## 13. State isolation

Reset the container and the world per test. Without it, failures nobody can trace accumulate.

- Keep a world template and restore it on every run
- Use fixed bot UUIDs — that is what makes permissions reproducible

---

## 14. Security

**Breach the MCP endpoint and console authority goes with it.** `command_exec` alone can grant op.
The design assumes installation on a production server.

- Default bind `127.0.0.1`; external exposure only through explicit configuration
- Token authentication is mandatory — with none configured, **refuse to start** (never warn and
  continue)
- **read-only is the default mode.** `command_exec` and other state-changing tools work only when
  explicitly enabled in config
- Do not relax any of these defaults for the convenience of a test

read-only mode alone is worth shipping independently. Do not blur that boundary.

The client mod has defaults of its own, for a player's screen instead of a server (§17.4).

### 14.1 Console activity log (2026-07-31)

Captured events and logs accumulate in **a buffer only the MCP client can read.** That made the
agent the one component on the server that operated without a trace — one line at plugin load, and
then nothing however much happened afterwards. Wrong default for software that can run console
commands.

It writes two lines per call. **One on arrival** (who, which tool, which arguments) and **one on
response** (how long it took, what came back). Two, because `wait_for` can hold a request for up to
a minute — log only on completion and the console is silent while it runs, leaving a stuck call
indistinguishable from no call at all.

Arguments and responses are truncated. The response budget is 25KB and the console is not where you
read it; the client already has the full payload.

Controlled by `activity-log: full | summary | off`. **Even at `off`, refused tokens and
state-changing tools are still logged.** Wanting a quiet console and giving up the record of what
the agent did to your server are different requests.

### 14.2 Self-signed certificates — revised to fingerprint pinning (2026-07-31)

The original policy was **"self-signed certificates are not supported"**, on the grounds that
supporting them *teaches every client to skip verification* — allow self-signed and clients end up
turning verification off, at which point having a certificate is pointless.

**That reasoning only holds when the client turns verification off.** Pin the fingerprint and it
inverts:

| | Trusts |
|---|---|
| Verification off | anything |
| CA verification | everything that CA signs |
| **Fingerprint pinning** | **that one certificate** |

Pinning is **narrower** than CA verification. So self-signed is allowed, but only reachable by
fingerprint.

- `session_start`'s `tlsFingerprint` — trusts that one certificate only
- With a pin, hostname verification is off. Name matching asks "was this issued for the host I
  typed", a pin asks "is this the exact certificate I was given" — the stronger question, and the
  only one a self-signed certificate can answer. Requiring both means matching SANs for no gain
- Connecting to a self-signed server without a fingerprint **fails.** "Skip verification" is not an
  option

**Why this changed.** A remote connection for a user without a domain took eight steps — keytool
twice, transferring the certificate, building a truststore, two `-D` flags on the MCP client. Four
of those came from the single problem of "make the client trust this certificate", and pinning
removes all four. The security properties are unchanged.

At startup the agent prints the block to paste into `session_start`
(host / port / token / fingerprint).

---

### 14.3 The token mints itself, and says where it is (2026-08-21)

**The rule is that the endpoint never opens unauthenticated. It was implemented as a refusal to
start, and those are not the same thing.**

What the refusal actually bought: a first start that fails, a token printed into a crash log, a
hand-copy into `config.yml`, a second start. Four steps to arrive at *a random secret nobody chose*
— which is what generating one produces directly. The secret is no weaker for having been written
by the plugin instead of pasted by a person; nobody was ever going to review it.

So an empty `auth-token` is now filled in and saved, and the start proceeds. The invariant is
unchanged and still enforced in `AgentSettings.validate()`: **no token, no endpoint.** Minting
happens before validation, and if the write fails it is skipped, so the refusal is still what
happens when a token cannot be had. An operator who sets their own token is unaffected.

**Why not hold the token in memory only.** It would change every restart, which makes it useless to
anything that has to be told it once, and it would never appear in the file an operator goes to
read. A token that cannot be looked up is worse than a token in a file that already had a place for
it.

**The handshake.** With the token generated rather than chosen, nothing on the client side knows it
— so the agent leaves it where a client on the same machine can look: host, both ports and token in
`~/.vitaminmcp/agents/<mcpPort>.properties`, written at startup and removed at shutdown
(`LocalHandshake`, in `contract` because it is by definition a thing two artifacts agree on).
`session_start` reads it, and takes no arguments at all for a local server.

This exposes nothing new. Anyone who can read that file is the user the server runs as, and that
user can already read `config.yml`, where the same token sits in the clear. Where the filesystem
can say so it is narrowed to `rw-------` anyway. `local-handshake: false` turns it off.

**Two limits, both deliberate.** The file is only consulted for a loopback host — a token minted
here says nothing about a server elsewhere, and quietly sending it there would turn a missing
argument into a leaked secret. And with several agents running, an unnamed `mcpPort` is an error
listing them rather than a pick: a proxied network is several servers, and guessing which one was
meant is how a test passes against the wrong backend.

### 14.4 The runner is chosen where the server is launched (2026-11-09)

Which program the server starts is decided by the person who starts the server, not by a tool
argument. The server uses the runner `VITAMINMCP_RUNNER_JAR` names, which the npm launcher sets, or
else the one runner beside `mcp-server.jar`. Using another one is an edit to the client's
configuration.

`runnerJar` is not in `session_start`'s schema. One passed anyway is accepted when it is the same
file as that runner, so prompts written before this still work, and a different one is refused.

---

## 15. Configuration and server startup (revised 2026-07-30)

The version matrix is `versions.yaml`, not code. Adding a version must be one configuration block
and nothing else.

```yaml
versions:
  - id: "1.21.8"
    paper: { version: "1.21.8", build: 60 }   # omit build for latest
  - id: "1.21.11"
    paper: { version: "1.21.11" }
```

**The protocol is deliberately absent from it.** The Node runner asks the server what it speaks
and selects the matching minecraft-data entry, so writing the number here would be a second place
for it to be wrong. A new version needs this block and a compatibility run.

### 15.1 Why not Docker (revised)

The original design used the `itzg/minecraft-server` Docker image. Dropped.

What startup actually needs is one thing: "bring up version X with a clean world", and that is
**download the jar from the PaperMC API and run it in a fresh directory.** Docker layers a daemon
and image layers on top, and when the development environment is Windows those layers are a WSL2 VM,
so world file I/O crosses a boundary and slows down. Measured, native startup is two to three
seconds.

Docker wins on exactly one point — parity with CI/Linux — and there is no such requirement now. If
one appears, add another implementation behind `ServerLauncher`. We do not build an abstraction
before there is a use for it.

### 15.2 Isolation

Keep a world template and restore it every run (§13). Native startup makes this simpler rather than
harder, because it is a directory copy. No Docker volume lifecycle to manage.

**This is genuinely needed.** During Stage 3 verification, a bot that an earlier diagnostic had
`op`ed persisted in `ops.json` and broke the scenario on its second run — exactly the "failures that
accumulate untraceably" that §13 warned about.

---

## 16. Distribution — how a stranger installs this (2026-08-21)

**The client half and the server half have opposite constraints, and one delivery mechanism was
being asked to cover both.**

The server half cannot be automated from here at all. It is a jar that goes in someone's `plugins/`
directory, on a machine this code may never see, and it stays a manual step. What it can stop being
is a *puzzle* — hence §14.3, and hence a `setup` MCP prompt: the client's own agent already has
shell access to wherever the server is, so the install is written down as instructions for it
rather than as a README section for a person. In Claude Code that surfaces as
`/mcp__vitaminmcp__setup`.

The client half was three jars, an absolute path and a `claude mcp add` line, none of which anyone
should be typing. It is now `npx -y vitaminmcp`.

### 16.1 Why npm, for a project with no JavaScript in it

The official MCP registry indexes npm, PyPI, NuGet, OCI and MCPB. **A jar on a GitHub release is
not one of them**, so "publish the jars and register them" was never available. Of what is:

| | Why not |
|---|---|
| MCPB bundle | No Java runtime type in the manifest spec; a `binary` bundle would have to carry a JVM per platform, and the artifact goes from 95MB to several hundred |
| OCI image | Requires Docker on the client machine to run an MCP server that already needs a JVM there. Two runtimes to have instead of one |
| PyPI / NuGet | The same wrapper, in a language even less related to this project |

npm wins on one thing the others do not have: `npx` is already how MCP clients launch local
servers, so the install line looks like every other install line. The package is a launcher and
nothing else — it finds a JDK, fetches the MCP server jar, and selects the Node runner.

### 16.2 The server jar is downloaded, not packaged

The Node runner source is staged separately and the Windows native fallback is a release asset, so
neither is mixed into the small MCP server jar or npm launcher.

So the package holds no jars; it downloads them from the release matching its own version, into
`~/.vitaminmcp/jars/<version>/`, and checks each against a SHA-256 **stamped into the package at
publish time**. That direction matters: a release asset can be replaced after the fact, a published
npm version cannot, so the immutable side is the one that gets to say what the bytes should be. The
checksum file names the version it was stamped for and the launcher refuses a mismatch, because the
one mistake this design invites — bumping the version without re-stamping — would otherwise
surface as a hash failure indistinguishable from a compromised download.

`mcp-server.jar` is small and nothing runs without it, so the launcher waits for it. With Node
available, no runner asset is downloaded; the Windows native asset is fetched only when Node is
not available and a bot session needs it.

The default transport is stdio because every MCP client supports it. `--http` is the local shared
alternative for clients that eagerly launch one stdio process per loaded project. It binds only to
loopback and gives each connection a separate `SessionTools` owner through `Mcp-Session-Id`; only
the JVM and server code are shared. The HTTP process is owned by a service manager; the stdio path
remains unchanged, JVM defaults included — the small fixed heap is applied only to `--http`, where
the process outlives every client.

The endpoint carries no token, and that is a boundary rather than an oversight to paper over: the
handshake token a stdio server reads from disk is protected by being the user's own child process,
and a loopback port is reachable by every account on the machine. The shared mode is therefore for
a single-user computer, and the install guide says so instead of the server pretending otherwise.
Requests carrying `Origin` are refused, which is what keeps a web page from reaching it.

A plain request-and-response endpoint cannot tell a client that has died from one that is quiet, so
a session expires after six hours without a call and takes its bots with it. A request in flight
keeps its session alive however long it runs.

On Windows the durable owner is an opt-in service, installed with `vitaminmcp service install`.
The installer copies the invoking npm package to a stable ProgramData path, verifies a pinned WinSW
binary, and runs under the passwordless service-specific `NT SERVICE\VitaminMCP` identity. That
identity receives access only to its installed runtime, logs and the user's `.vitaminmcp` cache,
plus read access to the Node executable and the JDK when those live somewhere the service could not
otherwise read, such as a user profile.
The client then needs only the loopback URL: no per-session hook owns or duplicates the JVM.

`C:\ProgramData` lets every local account create files in the folders beneath it, and a service
that loads code from such a folder runs whatever was planted there. The install directory is
therefore created with inheritance cut and only SYSTEM, Administrators and the service identity on
it, in one step so there is no moment it is writable; a directory of that name the installer did
not create — wrong owner, inherited permissions, or a link — is refused, not adopted.

The elevated half of the installer has no console anyone will see, so it writes what it did to a
file the unelevated half prints. A failed start includes the tail of the service logs for the same
reason.

The handoff is a file rename. Partial downloads use `.part`; `mcp-server` waits for the rename
rather than polling for a size, so it can never open a half-written asset.

**The native runner bundles only the supported versions of minecraft-data.** minecraft-data ships
every version of both editions — 426MB of JSON, 331MB of it Bedrock, which a Paper testing tool
can never reach. Its `data.js` reaches all of it through *static* `require()` calls hidden behind
lazy getters: free at runtime, but esbuild resolves each one while bundling and inlines the file.
That is how the runner asset went from an 88MB jar to a 564MB executable when the bot side moved to
mineflayer, and every user who has no Node installed downloads it.

`scripts/slim-minecraft-data.mjs` replaces the versions below the floor with a module that throws,
taking the asset to 134MB (147MB once 26.1 joined). The keep-set is **derived from `data.js`, not
from directory names**, because a version entry borrows files from older ones — 1.21.x reads out
of pc/1.16.1, pc/1.20, pc/1.20.2, pc/1.20.3 and pc/1.20.5 — so an obvious prune builds cleanly and
then fails on a bot that asks for a recipe. The floor comes from `SupportedVersions.FLOOR` rather
than being written down a second time.

The keep-set is **the floor and everything above it**, not the floor's own line. It was `1.21.*`
at first, which was the same set until 1.21.11 was followed by 26.1 rather than 1.21.12: a runner
built that way would have refused the newest server anyone runs while every other part of the
project supported it. A unit test now checks the bundle against `versions.yaml` entry by entry,
resolving each through its protocol the way the runner does, so the matrix cannot again promise a
version the runner does not carry.

The server-list ping names its version for the same reason. It happens before anything knows what
the server speaks, so minecraft-protocol otherwise falls back to the newest version it has heard of
and loads that whole data set to send a handshake — which both re-introduced the largest single
version and made every startup pay for it.

### 16.3 Release order

Three publishes, none of them reversible, and each depends on the last:

1. **GitHub release** — the jars must be downloadable before anything can pin them
2. **npm** — pins those exact bytes; the registry checks the package exists and that its
   `mcpName` claims this server name
3. **MCP registry** — `server.json`, published with `mcp-publisher` under `io.github.Backas03/*`,
   which GitHub OIDC proves ownership of from CI

Every check that can fail runs before step 1. Nothing here can be unpublished.

---

## 17. Attaching to a real client (2026-12-27)

A bot takes the real path through the protocol and stops where drawing starts. Whether a pack GUI
lines up, a glyph exists or a tooltip fits is decided after that point, in a program that only a
player runs. So the MCP server attaches to a Minecraft client that a person started, reads what it
drew, and can press its keys. §17.5 is about starting that client for the person.

The bots stay. A bot is light and several can join at once. A real client is for the questions a bot
cannot answer.

### 17.1 The game listens, on loopback

The mod opens an HTTP server on `127.0.0.1`, on a port the system picks, with a new token for every
start. It leaves both in a file under `~/.vitaminmcp/clients/`, readable by the owner. This is the
handshake of §14.3 again, for the same reason: there is nothing to configure and nothing to copy.

- **The address is not a setting.** The agent can leave loopback because a server may be far away. A
  person's own screen has no reason to be.
- **The token is there although only this machine can connect**, because every account on it can
  reach a loopback port. A request with an `Origin` header or a foreign `Host` is refused, which
  keeps web pages out.
- **A file does not mean a running game.** Files of crashed games stay behind, so a client counts
  only when it answers with the token and the same instance id.

Which session a client belongs to is asked of the agent, not taken from the address. The agent says
whether the player with that UUID is online. Behind a proxy every backend has the same address, and
through a tunnel every server is `localhost`; the UUID still tells them apart. While a player is joining
the server has no player object yet, but it has already written the line `UUID of player ... is ...` to
its log. That line counts as long as no later one says that the player entered the world or lost the
connection. Reading the log needs nothing new in the plugin, so it works with servers that already run an
older one. Without either answer the pairing falls back to the last pair or the address, and `pairedBy`
says that it did. As in §14.3, a doubtful match is a list and not a pick.

### 17.2 Why a mod

| | Why not |
|---|---|
| Capture and input through the operating system | Needs permissions on macOS, does not work the same under Wayland, and sees whatever covers the window. It also cannot say why something looks wrong |
| A plugin channel from the server | Does not exist outside play, where the pack prompt and the disconnect screen are. It would also let any server ask for the player's screen |
| The player presses F2 and the tool reads the file | Works without any of this, but nothing can be automated and there is no diagnosis |
| A Java agent without a loader | Would hook into obfuscated names up to 1.21.11 |

A mod sees the frame the game drew, the resource packs and their errors, and the screens outside play.
It needs Fabric Loader and not Fabric API, so there is one thing less to match to the game's version.

It is a Gradle build of its own under `client/client-mod`. In the main build, everyone who builds the
project would have to download Minecraft and have Java 25. The versions share one source and
override single files at the same path, as the bot backends did in §4.4. The handshake and message
classes of `contract` are compiled in as source, so both sides still read one definition.

### 17.3 Input goes in where the operating system hands it over

Calling the game's own "click slot 13" would be simpler, and it would pass where a player fails: with
the slot under a button, outside the window or on a block out of reach. So keys, mouse and
characters are given to the game at the point where the window system would give them, and the game
does the rest: key binds, what is under the cursor, what is in the crosshair, the packets.

- **What the game would ignore is a failure.** A letter with no field to go to, an attack during the
  pause after a swing at nothing, a click on a covered slot. A real game drops these silently, and a
  test that passes over them has tested nothing.
- **The step names its target, and the game has to agree.** The aim is compared with what the game
  itself points at before the button goes down.
- **The view is the exception.** `look_at` sets the angle instead of dragging the mouse, and the answer
  lists it under `shortcuts`. The click waits until the server has been sent the new direction, for
  the reason given in §11.
- **The person's own input is dropped while steps run.** A Shift held by a person would turn a plain
  click into a shift-click. Esc is the exception. Between two steps of a scenario the tool keeps the
  controls, so that no other caller comes in, but the person's input goes through.
- **The answer says what was aimed at, not what came of it.** The outcome is read from the screen and
  from the server.

### 17.4 Closed until the player opens it

The agent is read-only by default because a server is worth protecting. A player's client is their
screen and their account, so the mod's defaults are narrower still.

- **Only allowed servers are visible**, and only this machine is on the list at first. The check is
  made on the address the game is really connected to, again for the frame that is captured and for
  every tick of input. Title screen, server list and singleplayer are never visible. The address is
  all the mod can check, and a tunnel gives a distant server the address of this machine. Naming the
  port is what keeps such a server out, and the install guide says so where it lists the defaults.
- **Control is off.** The input acts with every right of the account that is logged in, and the one
  choosing it is a model that reads chat, signs and item names written by others. That is a decision
  for the person at the game, so it is a line in a file on their side. No VitaminMCP tool can change it,
  and the refusals tell the model to ask the person. Nothing stops an assistant that may edit files on
  that machine from editing this one: what it may write is decided where the assistant runs, not here.
- **Control also needs an agent that is not read-only**, and the player confirmed by UUID. Otherwise
  the client would be a way around read-only: a real player can do what `command_exec` was not allowed
  to.
- **While joining, the same rule holds and only the open screen can be used.** The window that opens then
  is often the resource pack prompt, and a test that cannot pass it needs a person at every start. The
  address or the last pair is not enough to click it, because the caller writes the address and a proxy
  moves the player to another server behind the same one. The request also says that it is meant for the
  time of joining, and the mod refuses it at any other time. Otherwise what an agent confirmed for one
  server could be carried out on the next, because a switch starts with the same phase. A proxy can also
  move a player who has not entered the first server yet. The mod sees the joining begin again when the
  next server sends its list of features, counts that as another visit, and refuses what was asked for the
  one before. Two things are not told apart: a window that the proxy itself sends, and a server whose log
  filter hides that players leave but still shows their login.
- **A shared `--http` server has no client tools** unless it was started with them. Its endpoint has no
  token (§16.2), so everyone who can reach the port could look at the screen.
- **What happens is visible to the person.** The edges of the window glow while the client is in use,
  stronger and pulsing while it is under control. The title says so too, for a window that is covered
  or whose graphics driver refuses the glow, and the game's log has a line for every picture and every
  run. The glow is drawn on the finished window, after the game has drawn its own picture and just
  before it is shown. The pictures are read from the game's own picture, so they never have it.
- **A picture at another resolution does not touch the window.** The game lays out and draws a few
  frames at the size asked for, as if the window had been resized, and the window keeps showing its last
  picture meanwhile. Resizing the real window would move it on the person's screen, and could not go
  beyond the monitor. For those frames the slots and buttons are not where the person sees them, so
  their clicks and keys in a menu are left out, and the steps of an action wait. It does not start while
  the person holds a mouse button in a menu, because letting go would drop the item somewhere else. An
  anvil does not send its text to the server again: a look must not write.

### 17.5 Starting the game through the person's launcher

`client_launch` saves the person one step: starting the game and joining. It does that by asking the
MultiMC they already use and are signed in to.

**Why not start the game ourselves.** That would need a login of our own, tokens on disk, the download of
the game, its libraries and Java, and an application registered with Microsoft that every user's login
hangs on. The person's launcher has solved all of it, and the account stays where they put it. The price
is that a launcher tells us almost nothing.

**What it does tell** is the code with which its process ends. An error before the game starts is passed on
at once, instead of after 15 minutes of waiting. So a helper of ours starts MultiMC and waits for that code.
We listen only until the game connects. On a Mac we go on while MultiMC runs, so that a later answer can
say whether the open MultiMC is one we started.

**Why the first answer already sends the person to look.** What MultiMC waits for, a sign-in, a click or a
download, is visible only in its window, and we do not read its account file.

**Why `not_taken` exists, and is no failure.** A second MultiMC hands its request to the open one and ends
with 0. On a Mac the open one gets nothing, because the path of its socket in the usual temporary folder is
longer than macOS allows. The second one still ends with 0, so the code does not tell the two apart. The
only hint is that no game has started five seconds later. That is a guess, so a game that comes after all is
let in. We do not give MultiMC a shorter temporary folder, because its lock lies in the same one: it would
not notice a MultiMC the person opened, and both would write the same accounts.

**Why only MultiMC.** Each launcher differs in how it is called, where its data is and what it writes when
a game starts. One that is supported has to be tried by hand, because CI cannot run a real launcher with
a real account. A person with another launcher starts the game and attaches, which needs none of this.

- **The person names the program.** Several copies may be installed, and the copy decides which account
  plays. So the path is a variable of the MCP server and not an argument of the tool, and nothing is
  searched for. The same goes for control. This is the reason of §14.4 once more.
- **An instance of its own.** Putting a mod into an instance the person plays with would change their game.
  Ours is built under another name and renamed when it is complete, because MultiMC looks at a new
  folder once. A file in it marks it as ours. A folder without that file, or one in which something
  leads elsewhere, is left alone. What the person changes in it stays.
- **MultiMC is given a placeholder, not the server.** The address in its command line ends in `.invalid`
  and names one start. The server, the permission to control and two one-time secrets are in a file
  readable by the owner, which the mod deletes as it reads it. So nothing secret is in a command line or
  in MultiMC's log, permissions of one start do not stay in the instance for a game started by hand, and
  a game without our mod joins nothing.
- **An open connection is the lifeline.** The mod connects to a loopback port of the MCP server and ends
  the game when that connection breaks. However the server ends, the operating system closes it. A
  heartbeat would have to tell late from dead, and gets it wrong when the computer sleeps or a debugger
  holds the process. A game that comes up after its start was given up finds no file and ends itself.
- **Only a server on this computer.** Host, ports and token have to match a local handshake, and the
  process that wrote it has to be alive with the same start time. Without that, a forwarded port would
  pass for a local server. The mod compares the real address again at every connection, so a transfer
  leads nowhere.
- **The person's own game comes first.** The account is not known before the start, because it is in the
  file that also holds the tokens, and that file is not opened. So the mod reports the name from the
  launch arguments, and the agent is asked whether that player is online: before the game goes on, and
  again before it joins. No answer counts as yes.
- **What the person stopped stays stopped.** After Esc, or when a game ends without having been asked to,
  no new one starts for 60 seconds, also not from a restarted MCP server. A person who closes the
  window and a crash look the same from here.
- **Not with `--http`.** Every account on the computer could start a game with this person's account
  (§16.2).
- **Not with administrator rights.** The game and every mod in it would inherit them. On Windows the
  check is the integrity level of the process, so with UAC turned off or in the built-in Administrator
  account nothing is started at all. That is a loss for those users, and there is no switch for it,
  because attaching still works for them.

These barriers bind a model that has only the tools. One with a shell can read and change the same files
as the person.

---

## Open questions

- Naming rules for MCP tool namespaces (the per-server prefix format in matrix mode)
- Resource ceiling for multiple bot instances (how many concurrently is realistic — needs measuring)
- Criteria for deciding when to bring in our own Yggdrasil (3.2)
- Whether Via translation error can be detected automatically (currently native cross-checking, by
  hand)
