# AutoBuild

A client-side Fabric mod for Minecraft **1.21.11**. It builds the Litematica schematic you are standing in: it walks, aims, picks the item and clicks, like a player would.

> **Only use it in single player, or on servers whose rules clearly allow automatic building.** On a server the mod asks you to confirm this before the first build. It does not hide itself, it sends no fake packets and it has no anti-cheat bypasses. The smooth movement is there to look natural, not to get past a server's checks. Buying and homes are automation too: check the rules for them as well.

## Install

You need Java 21 and these mods for 1.21.11 in your `mods` folder:

| Mod | Tested with | Why |
|---|---|---|
| [Fabric Loader](https://fabricmc.net/use/installer/) | 0.20.1 | Loads mods |
| Fabric API | 0.141.7+1.21.11 | Keys, HUD, tick events |
| Litematica | 0.26.17 | Loads schematics and shows them in the world |
| MaLiLib | 0.27.21 | Litematica needs it |
| `autobuild-1.2.0.jar` | | This mod |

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

### Food, supplies and homes

All of this is **off** until you turn it on in the menu (`B`), because it spends your in-game money or replaces homes. It follows the DonutSMP menus.

| Option | What happens |
|---|---|
| Auto eat: Steak or Golden carrots | Eats at 7 of 10 food bars or less. When you have none, it types `/ah steak stack` or `/ah golden carrot stack` and clicks the first listing with a fair price, also when Supplies is set to Give commands |
| Supplies: DonutSMP or Hugo SMP | Missing blocks: first `/order` > Your Orders > Edit Order > Collect Items (Use orders), then `/ah <block>` |
| Supplies: Give commands | Missing blocks with `/give`. Food still comes from `/ah` |
| Price limit, Buy limit | A listing is skipped when it costs more per item than the cheapest one on the page times the price limit, or more than the buy limit in total |
| Block family | If gray concrete is above the buy limit, it buys the first colour from `/ah concrete` that fits the limits. The build then differs from the schematic |
| Use home, Use backup home | On each layer: `/delhome N` and `/sethome N`. **This replaces the homes with these numbers.** Give commands uses `/tp` instead |
| Layer failsafe, Layer fall Y | When your feet are more than 2 blocks below the layer: stand still and `/home N`. The backup is next if that fails, if returning 3 times does not help, or if you suffocate |
| Support | A block that floats gets a row of this block to the nearest solid block. You remove the supports yourself |
| Webhook | Sends the mod's chat messages to your Discord webhook, without coordinates. The address is saved as plain text in `config/autobuild.json`, so do not share that file |
| Debug | Writes commands, menus and prices to the game log |

**Names:** `/ah` always gets the game's own English item names. Resource packs with colored or changed names and other languages make no difference.

**Prices** are read from the listing's lore: one line that is only a price, like `$ 31.2K` (K, M, B and T work). A listing without exactly one such line is never bought. The price is for the whole stack. If a confirm page shows a higher price, it stops. If a bought item does not arrive in 10 seconds, it does not buy that item again until you pause and resume.

**Menus:** closing Collect Items closes everything. Closing Your Orders makes the server open the Orders page again, so the mod waits for that page and closes it too. Building goes on only when no menu is left. This also happens when you start or resume. Menus that you open yourself during a build are never closed: the build waits for you. The only exception is an auction or orders page within 30 seconds after the mod used one, or after start or resume.

There is no `/shop` and no `/sell`.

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
| Could not get ...: none for sale | Nothing on the first page fits. It tries again after 30 seconds |
| Could not get ...: /ah opened no auction house | This server may not have `/ah`. It tries again after 5 minutes |
| Could not get ...: every listing is above your buy limit | Raise the buy limit, or turn on Block family |
| Could not get ...: the item did not arrive | Check what happened, then press `H` twice |
| Your inventory is full | Make room. Buying needs one empty slot |
| No home brought you back | Walk back and press `H` |
| Supports to remove: N | The mod placed them to build something that floats. Break them yourself |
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

Turns speed up, slow down and bend a little. Click spots, walking lines and pauses vary. The camera never stops at exactly 0, 90, 180 or 270 degrees, or straight up or down. Every click is still checked first, so this does not cost accuracy.

## Limits

- It cannot fly, swim, climb ladders, or build scaffolding for itself. If it cannot get up somewhere, it stops with a message.
- It stands only in the middle of blocks. A few turned blocks on thin, high walls need a player at the very edge: place those by hand.
- It never breaks blocks, not even wrong ones.
- Place these by hand: water, lava, fire, lily pads, plants in pots, filled cauldrons, farmland. Text on signs and items in chests are not copied.
- What neighbours decide is not checked: fence connections, stair corners, rail curves, redstone power.
- It does not open chests or shulker boxes. It only looks at the first page of `/ah` and `/order`.
- The menus and commands were tested on a test server that copies the DonutSMP menus from screenshots, not on the real server.
- It builds every layer from the starting layer up and ignores Litematica's render layers.
- A server can refuse any placement. No client mod can force it.

## Settings

`config/autobuild.json`, or the menu. Hover an option for help. Values outside the limits are corrected and broken values go back to the default.

- **Type a value:** click the number, type, press Enter. Red means it is not a number inside the limits, and then nothing changes. Hover the number to see the limits. The slider moves in bigger steps.
- **Hidden options:** an option that belongs to a switch only shows while that switch is on.
- **Hold aim:** after a block with a direction, the camera stays for this long before it turns to a normal block or walks on. The game works in steps of 50 ms, so 135 ms becomes 150 ms. Off is the same as 0.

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
| `Supplier`, `Market` | Orders and auction house, prices |
| `Menus`, `Typing` | Closing menus, typing commands |
| `Homes` | Checkpoints and the layer failsafe |
| `Webhook` | Discord messages |
| `Config`, `Setting` | Options |
| `Hud`, `gui/` | What you see |

## Sources and licence

MIT, see `LICENSE`. Written from scratch. Ideas for the menu, path search and pacing come from [donut-area-miner](https://github.com/XylexSki/donut-area-miner) (MIT). No code was copied.

- The confirm page (red pane left, item, lime pane right) follows [UltimateDonutSMP-V2](https://github.com/BeestoXd/UltimateDonutSMP-V2/issues/251), a public copy of the DonutSMP menus. No code was copied.
- Versions: [Fabric example mod, branch 1.21.11](https://github.com/FabricMC/fabric-example-mod/tree/1.21.11), [Fabric Maven](https://maven.fabricmc.net/), [Mojang version manifest](https://piston-meta.mojang.com/mc/game/version_manifest_v2.json)
- [Litematica](https://github.com/sakura-ryoko/litematica) and [MaLiLib](https://github.com/sakura-ryoko/malilib) for 1.21.11, both LGPL-3.0, from [their Maven](https://masa.dy.fi/maven/sakura-ryoko/). They are used through their public classes and are not included in the jar.
