# MCreator: AI-directed fake players for Minecraft clips

Claude spawns fake players, choreographs them (fights, chat, emotes), and records the
whole thing with **Flashback**. You open the replay, set the camera, and export it as a vertical clip.

```
 Claude Desktop ──(MCP)──▶ MCreator plugin (Paper server) ──(plugin message)──▶ Companion mod (your client) ──▶ Flashback
                               │
                               ├─ Actors: fake players that walk, sprint, jump, PvP, crouch, chat, die
                               └─ Scenes: timed scripts ("spawn, talk, fight, wait until X dies, marker, end")
```

This folder contains two projects:

| Folder | What | Runs on | Build with |
|---|---|---|---|
| `MCreator/` (this folder: `pom.xml`, `src/`) | The server plugin | Paper **1.21.11** server | Maven |
| `MCreator/companion-mod/` | Small Fabric mod that controls Flashback | Your Minecraft **client** (Fabric 1.21.11) | Gradle |

---

## 1. Build the plugin

1. Open the `MCreator` folder in IntelliJ (you already have it as a project).
2. If IntelliJ asks, click **Load Maven project**.
3. Open the **Maven** panel (the "m" icon on the right) → `MCreator` → `Lifecycle` → double-click **package**.
4. The jar is at `MCreator\target\MCreator-1.0.jar`. Use that one, not the `original-...` one.
5. Put it in your server's `plugins` folder and start the server (Paper 1.21.11, Java 21).

The console should say: `MCP server listening on http://127.0.0.1:8765/mcp`

---

## 2. Build the companion mod (Fabric)

You only do this once. Gradle downloads Minecraft and Fabric the first time, so it takes a few minutes.

1. In IntelliJ: **File → Open…** → select the **`MCreator\companion-mod`** folder (the one with
   `build.gradle` in it) → **Open as Project** → **Trust Project**.
   Open it as its *own* project, not inside the plugin project.
2. Make Gradle use Java 21: **File → Settings → Build, Execution, Deployment → Build Tools → Gradle**
   → set **Gradle JVM** to a Java **21** JDK (you have JDKs in `C:\Users\Kalo\.jdks`; IntelliJ can
   also download one from that dropdown).
3. Wait for the Gradle sync to finish (progress bar at the bottom).
4. Open the **Gradle** panel (elephant icon on the right) → `mcreator-companion` → `Tasks` → `build`
   → double-click **build**.
   *(Or in IntelliJ's Terminal: `.\gradlew build`)*
5. The mod is at **`companion-mod\build\libs\mcreator-companion-1.0.0.jar`**.
   Ignore any `-sources` jar if one is there.

### Install it in your client

Use a **Fabric 1.21.11** profile, from the official launcher with the Fabric installer, the Modrinth App, or Prism.
Lunar Client can't load your own mods, so use one of those instead. Your `mods` folder needs:

- `fabric-api` (for 1.21.11)
- `flashback` (for 1.21.11)
- `mcreator-companion-1.0.0.jar` (yours)

Join your server and run `/mcreator mcp`. It should say **Companion mod on your client: yes**.

> If the build fails with "Unsupported class file major version" or similar, the Gradle JVM isn't 21. Redo step 2.
> If it fails on the `fabric-loom-remap` plugin, check `fabricmc.net/develop` for the current
> Loom version for 1.21.11 and change `loom_version` in `gradle.properties`.

---

## 3. Connect Claude Desktop (and Cowork)

Claude Desktop starts local MCP servers as a program. The plugin jar contains a tiny bridge for that,
so you don't need Node or Python.

1. Copy `MCreator-1.0.jar` somewhere stable, e.g. `C:\Users\Kalo\MCreator\MCreator-1.0.jar`.
   You can also use the copy in your server's plugins folder.
2. In Claude Desktop: **Settings → Developer → Edit Config**. This opens `claude_desktop_config.json`.
3. Add this. If you already have `mcpServers`, just add the `"mcreator"` entry:

```json
{
  "mcpServers": {
    "mcreator": {
      "command": "java",
      "args": [
        "-cp", "C:\\Users\\Kalo\\MCreator\\MCreator-1.0.jar",
        "master.com.mCreator.bridge.StdioBridge",
        "http://127.0.0.1:8765/mcp"
      ]
    }
  }
}
```

4. Fully quit Claude Desktop (tray icon → Quit) and open it again. "mcreator" appears in the connectors/tools list.

- **If `java` isn't on your PATH**, use the full path, e.g.
  `"command": "C:\\Users\\Kalo\\.jdks\\temurin-21\\bin\\java.exe"` (check the folder name in `.jdks`).
- **If you set `mcp.token`** in `config.yml`, add it as a 5th item in `args`.
- **If the server runs on another PC**, set `mcp.host: 0.0.0.0` and a `token`, and use that PC's IP in the URL.
- **Claude Code** can connect directly without the bridge: `claude mcp add --transport http mcreator http://127.0.0.1:8765/mcp`

Then just ask, for example:

> "Make a 30 second clip where a noob trash-talks a pro and gets destroyed. Record it from my view, I'm Kalo."

---

## 4. Making the actual video

1. Claude runs a scene with a `record` block. Your Flashback starts automatically, the scene plays,
   and Flashback finishes and **saves the replay**. Markers show up on the timeline (red "KO" etc.).
2. Open the Flashback replay browser (from the title screen) → open the newest replay.
3. Jump to the markers, add camera keyframes (or spectate an actor), then **Export**.
   For TikTok or Shorts, set the resolution to **1080 × 1920**.

Tip: in Flashback you can also hide the GUI and chat. You'll usually want chat visible when actors trash-talk.

---

## In-game commands (`/mcreator`, alias `/mcr`, permission `mcreator.admin`, op by default)

| Command | What it does |
|---|---|
| `/mcreator list` | Show all actors (goal, health, kills, position) |
| `/mcreator spawn <name> [skin]` | Spawn an actor 3 blocks in front of you, facing you |
| `/mcreator remove <name\|all>` | Remove actors |
| `/mcreator fight <actor> <target> [skill]` | Make an actor fight another actor or a player (0 = noob, 1 = pro) |
| `/mcreator kit <actor> <netherite\|diamond\|iron\|golden\|leather\|none>` | Armour + sword |
| `/mcreator say <actor> <message>` | Actor talks in chat |
| `/mcreator play <scene>` | Play a saved scene (`@player` = you) |
| `/mcreator stop` | Stop the running scene (saves the recording) |
| `/mcreator scenes` | List saved scenes |
| `/mcreator status` | Progress and log of the current or last scene |
| `/mcreator record <start\|stop\|mark> [color] [text]` | Control your own Flashback |
| `/mcreator camera follow <actor> [dist] [height]` / `camera release` | Orbit-follow an actor |
| `/mcreator mcp` | Is the MCP server running, and do you have the companion mod? |
| `/mcreator reload` | Reload `config.yml` and restart the MCP server |

Try it without AI: `/mcreator play example_1v1`

---

## Tools Claude gets

| Tool | What it does |
|---|---|
| `get_world_info` | Players (position, facing, gamemode, has companion mod), actors, worlds, saved scenes |
| `spawn_actor` | Name, skin (any Minecraft username), location, kit or per-slot items, max health |
| `control_actor` | walk, sprint, follow, fight, flee, stop, jump, sneak, unsneak, swing, say, look_at, emote, teleport, heal |
| `equip_actor` | Armour and held items |
| `remove_actors` | One actor, or `all` |
| `run_scene` | Run a scripted clip (optional recording, saving with `save_as`) |
| `play_saved_scene` / `list_saved_scenes` | Reuse scenes |
| `scene_status` / `stop_scene` | Follow progress (deaths, killers, errors) or stop |
| `recording` | start / finish / mark Flashback for a player |
| `camera` | Place the camera player, or make them follow an actor |
| `set_environment` | Time and weather |
| `show_title` | Big title text for hooks |
| `get_log` | Recent events |
| `run_command` | Console commands. **Hidden unless** `mcp.allow-console-commands: true` |

### Locations
Every location can be absolute or relative:

```json
{"x": 100, "y": 64, "z": -20, "world": "world", "yaw": 90}
{"player": "Kalo", "forward": 6, "right": -2, "up": 0}
{"actor": "ProPlayer", "forward": 3}
```

Relative positions follow where that player is looking, so `forward: 6` means "6 blocks in front of me".

### Scene format
See `plugins/MCreator/scenes/example_1v1.json` (created on first start). A scene has
`name`, optional `record` (`player`, `pre_roll`, `post_roll`, `camera`), `cleanup`, and `steps`.
Each step has a `"do"` field:

`spawn, remove, walk, sprint, follow, fight, flee, stop, jump, sneak, swing, say, look_at, emote,
equip, teleport, heal, set_health, marker, camera, title, broadcast, sound, time, weather, command,
wait, wait_for`

- `wait`: `{"do":"wait","ticks":40}` (20 ticks = 1 second)
- `wait_for`: `{"do":"wait_for","event":"dead","name":"Noob123","timeout":900}`. The events are
  `dead`, `arrived`, `idle` and `fight_over`. Use `names: [...]` with `mode: "any"` for "whoever dies first".
- Emotes: `crouch_spam`, `spin`, `jump`, `nod`, `look_around`, `wave`
- `"@player"` anywhere in a scene is replaced by whoever plays it.

---

## How the code works

```
src/main/java/master/com/mCreator/
├── MCreator.java            Main class: wires everything together, starts the MCP server
├── nms/
│   ├── Reflect.java         Reflection helpers (from NPCLight)
│   └── PacketBridge.java    Builds the raw packets for fake players (from NPCLight,
│                            + health for the death animation, + crouch pose)
├── npc/
│   ├── PacketNPC.java       The visible fake player. Packets only: skin, armour, movement,
│   │                        swing, hurt flash, crouch, death fall-over. Movement is sent as
│   │                        exact 1/4096-block deltas so it never drifts.
│   ├── Skin.java / SkinCache.java   Mojang skin lookup + skins.yml cache (from NPCLight)
├── actor/
│   ├── Actor.java           One actor = invisible zombie "body" (physics, hitbox, knockback,
│   │                        armour maths, fall damage) + PacketNPC on top. Every tick it:
│   │                        runs its goal (move/follow/fight/flee/emote) → sets the body's
│   │                        velocity at real player speeds → jumps 1-block steps → copies
│   │                        the body position to the fake player. Fight AI: sprint in,
│   │                        strafe, crit-jump, hit on weapon cooldown, W-tap after sprint hits.
│   ├── ActorManager.java    All actors, the tick loop, name lookup, event log
│   ├── ActorListener.java   Damage on a body → hurt animation or player-style death;
│   │                        stops zombies burning, converting or being targeted
│   ├── ActorEvent.java      "X died" / "X arrived" (scenes wait on these)
│   └── Weapons.java         Vanilla damage, attack cooldown and armour numbers
├── scene/
│   ├── ActionExecutor.java  Every action ("do": ...) lives here. Used by tools AND scenes
│   └── SceneManager.java    Runs scripts tick by tick: wait / wait_for, recording
│                            pre-roll and post-roll, saving and loading scenes/*.json
├── record/
│   └── RecordingService.java  Sends start/finish/mark to the companion mod on channel
│                              mcreator:control, reads replies on mcreator:status,
│                              places or follows the spectator camera
├── mcp/
│   ├── McpServer.java       Tiny HTTP JSON-RPC server (MCP "Streamable HTTP")
│   └── McpTools.java        The tools above. Runs each call on the main thread
├── bridge/
│   └── StdioBridge.java     stdin/stdout ↔ HTTP, so Claude Desktop can launch it
└── command/
    └── MCreatorCommand.java /mcreator
```

**Why a zombie inside every actor?** Same reason as NPCLight. A packet-only player has no server entity,
so nothing can hit it and it has no physics. The invisible zombie gives gravity, collisions, step-up,
knockback and armour reduction for free. Players in **spectator** (the camera) are never sent the zombie,
so it can't appear in your replays.

**Companion mod:** it registers channel `mcreator:control`, which is how the plugin knows you have it.
When a message arrives it runs Flashback's own client commands (`/flashback start`, `/flashback finish`,
`/flashback mark <color> true <text>`). It never touches Flashback's code, so Flashback updates don't break it.

---

## Limitations

- **Exporting is manual.** Flashback has no reliable automatic export from another mod.
- **Actors aren't real players** to other plugins (anticheat, tab plugins, `/list`).
- **Actors move like a decent player, not a cracked one.** The fight AI is a simple model; tune `skill` per fight.
- **Bodies are never saved.** If an actor's chunk unloads, the actor disappears. Keep scenes near the camera.
- **"MCreator" is already the name of a popular mod-making tool.** Consider renaming if you publish this.
