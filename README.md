# AutoBuild

A client-side Fabric mod for Minecraft **1.21.11**. It builds the Litematica schematic you are standing in: it walks, aims, picks the item and clicks, like a player would.

> **Only use it in single player, or on servers whose rules clearly allow automatic building.** On a server the mod asks you to confirm this before the first build. It does not hide itself, it sends no fake packets and it has no anti-cheat bypasses.

## Install

You need Java 21 and these mods for 1.21.11 in your `mods` folder:

| Mod | Tested with | Why |
|---|---|---|
| [Fabric Loader](https://fabricmc.net/use/installer/) | 0.20.1 | Loads mods |
| Fabric API | 0.141.7+1.21.11 | Keys, HUD, tick events |
| Litematica | 0.26.17 | Loads schematics and shows them in the world |
| MaLiLib | 0.27.21 | Litematica needs it |
| `autobuild-1.0.0.jar` | | This mod |

The server needs nothing.

## Use

1. Put a `.litematic` file in the `schematics` folder. An example is in `examples/`.
2. Open Litematica (`M`), load the schematic and place it where you want it. Turn or mirror it there if you like.
3. Put the blocks in your inventory. In creative mode you don't need any.
4. Stand inside the placement and press **`H`**.

| Key | Does |
|---|---|
| `H` | Start, pause, resume |
| `B` | Open the menu: settings, progress, missing materials, cancel |
| not set | Cancel |

Change them in Options > Controls > Key Binds > AutoBuild.

**Auto** walks and builds from the starting layer upwards. To get up with the walls it jumps and puts wall blocks below itself. Doors and gates come last. **Printer** never walks: you move, it places what is in reach. In both modes the mod waits while you use attack, use or, in Auto, a walking key, and while a menu is open.

### What the messages mean

| Message | What to do |
|---|---|
| Stand inside an enabled schematic placement first | Walk into the schematic box. It tries again every 2 seconds |
| You are inside multiple overlapping schematics | The mod cannot choose for you. Move to a part that only one placement covers, or disable the others in Litematica |
| Missing 12 Oak Planks | Get the items. It goes on by itself |
| ... has no block next to it to click on | Place any block next to it, then press `H` |
| ... needs a supporting block first | A torch needs a wall, a lantern needs a ceiling, sand needs a floor |
| ... needs a place to stand from where it faces the right way | See the next section. Build a step or a platform, then press `H` |
| ... needs a block on its east or west side to click on | A sideways log copies the face it is placed on. Put a block there first |
| ... needs a block beside or above it, because it hangs from the top | Same for upside-down stairs, top slabs and top trapdoors |
| ... cannot be reached on foot | Build a stair or scaffold, or use Printer mode and climb yourself |
| Different in the world: N | The mod never breaks blocks. Remove them yourself |
| The server undid the last 3 blocks | The area may be protected, or automation is blocked. If items look gone afterwards, move a stack in your inventory: the server then sends the real contents |
| Turn off Easy Place in Litematica first | Easy Place changes what a click does |

## How blocks get the right direction

The mod does not guess from your yaw. For every block it tries the spots you can really see and click, turns the player to that spot in a simulation, and asks Minecraft's own placement code what would come out. It only clicks when the answer matches the schematic. Right before the click it checks again with the real crosshair. Afterwards it checks what the server kept.

So some blocks need a certain place to stand:

- **Piston, dispenser, barrel facing up:** you look down at it. Facing down: you must stand below and look up.
- **Observer:** the other way round. Its face points where you look.
- **Stairs, furnaces, repeaters, doors:** depends on the side you stand on. Upside-down stairs and top slabs need a click on the upper half of a neighbour or on a ceiling.
- **Logs, wall torches, buttons, hoppers, ladders:** depends on the clicked face, so that neighbour must exist.

In Auto mode it walks to such a place if there is one.

## Limits

- It cannot fly, swim, climb ladders, or build scaffolding for itself. If it cannot get up somewhere, it stops with a message.
- It stands only in the middle of blocks. A few turned blocks on thin, high walls need a player at the very edge: place those by hand.
- It never breaks blocks, not even wrong ones.
- Place these by hand: water, lava, fire, lily pads, plants in pots, filled cauldrons, farmland. Text on signs and items in chests are not copied.
- What neighbours decide is not checked: fence connections, stair corners, rail curves, redstone power.
- It only uses your own inventory. It does not open chests or shulker boxes.
- It builds every layer from the starting layer up and ignores Litematica's render layers.
- A server can refuse any placement. No client mod can force it.

## Settings

`config/autobuild.json`, or the menu. Hover an option for help. Values outside the limits are corrected and broken values go back to the default.

## Build

```
./gradlew build
```

The jar is in `build/libs/`. `./gradlew test` runs the unit tests. `./gradlew runClientGameTest` starts a real client, builds real Litematica placements and compares every block on the server.

Litematica and MaLiLib come from `https://masa.dy.fi/maven/sakura-ryoko`.

## Code

| File | Does |
|---|---|
| `AutoBuild` | Entry point, keys |
| `Builder` | One build: start, pause, holds, clicks, confirming |
| `Plan` | Reads the placement, compares it with the world, counts materials |
| `Fit` | Which block properties count |
| `Clicks` | Finds the spot, rotation and crouch for a block |
| `Targets` | Picks the next block and where to stand |
| `PathSearch`, `WorldGround`, `Walker` | Walking |
| `Aim`, `Keys`, `Stock` | Camera, keys, inventory |
| `Config`, `Setting` | Options |
| `Hud`, `gui/` | What you see |

## Sources and licence

MIT, see `LICENSE`. Written from scratch. Ideas for the menu, path search and pacing come from [donut-area-miner](https://github.com/XylexSki/donut-area-miner) (MIT). No code was copied.

- Versions: [Fabric example mod, branch 1.21.11](https://github.com/FabricMC/fabric-example-mod/tree/1.21.11), [Fabric Maven](https://maven.fabricmc.net/), [Mojang version manifest](https://piston-meta.mojang.com/mc/game/version_manifest_v2.json)
- [Litematica](https://github.com/sakura-ryoko/litematica) and [MaLiLib](https://github.com/sakura-ryoko/malilib) for 1.21.11, both LGPL-3.0, from [their Maven](https://masa.dy.fi/maven/sakura-ryoko/). They are used through their public classes and are not included in the jar.
