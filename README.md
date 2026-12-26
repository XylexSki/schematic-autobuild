# AutoBuild

A client-side Fabric mod for Minecraft **1.21.11**. It builds the Litematica schematic you are standing in: it walks, aims, picks the item and clicks, like a player would.

> **Only use it in single player, or on servers whose rules clearly allow automatic building.** On a server the mod asks you to confirm this before the first build. It does not hide itself. Auto and Printer only send what a normal player would and have no anti-cheat bypasses, unless you turn on [Easy place](#easy-place). To turn a block, that follows the "block facing bypass" of the Pawly client, which tells the server another view than the one on your screen. The smooth movement is there to look natural, not to get past a server's checks. Buying and homes are automation too: check the rules for them as well.

## Install

You need Java 21 and these mods for 1.21.11 in your `mods` folder:

| Mod | Tested with | Why |
|---|---|---|
| [Fabric Loader](https://fabricmc.net/use/installer/) | 0.20.1 | Loads mods |
| Fabric API | 0.141.7+1.21.11 | Keys, HUD, tick events |
| Litematica | 0.26.17 | Loads schematics and shows them in the world |
| MaLiLib | 0.27.21 | Litematica needs it |
| `autobuild-1.14.0.jar` | | This mod |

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

**Auto** starts on the schematic layer you stand on and builds upwards, every time you press `H`, also after a pause. Stand on the ground for the whole build, or on a finished layer to go on from there. Lower layers are left alone until you press `H` down there. Only when you resume outside the schematic, it goes on where it was. To get up with the walls it jumps and puts wall blocks below itself. Doors and gates come last. **Printer** never walks: you move, it places what is in reach on every layer.

**Next block:** a white outline and a white line from your feet show the block that comes next, also through walls. The way there is red. Turn it off with Show next block. F1 hides it too.

**Status:** the cards in the bottom left corner show what it is doing, the speed, this session and how many blocks are left. News, such as a purchase, shows on a line above them for 10 seconds. Only a message that is wider than your screen goes to the chat, in red. Nobody else sees it.

In both modes the mod waits while you use attack, use or, in Auto, a walking key, and while a menu is open.

### Teamwork

Off until you turn it on. Everyone who builds the same schematic needs AutoBuild with Teamwork on. Each layer is split like a pizza between you and the players within 64 blocks. You do your part first, then help with the rest.

While your build runs, each player has a color:

- The blocks that are left on the lowest open layer have the color of the player whose part they are in. It shows up to 400 of them, within 24 blocks of you.
- The next block of each player has an outline in their color, with a line from their feet. Your way is in your color too, instead of red.
- The card in the bottom left corner lists the names with their colors.

The mods do not talk to each other. So the next block of the others is a guess: the closest one in their part. A player who only stands near you counts as a builder too, because the mod cannot tell. The colors are the same on every screen when all of you see the same players nearby. Show next block turns the markers off.

### Walking

Auto finishes one layer at a time. It walks into the middle of a group of open blocks, builds everything in reach, and then goes on to the next group close by. For that it compares how many blocks it can reach from a spot with how far away the spot is. It prefers blocks with little left to build around them, so it does not have to come back for leftovers.

| Option | What happens |
|---|---|
| Block order (Closest first) | Closest first goes on with the blocks around you. Farthest first starts each layer at the far end, up to about 50 blocks away, and builds back, which is usually a longer way. Both build everything in reach before they walk on |
| Just Sprint (on) | Sprints on longer ways, and brakes before edges, jumps and the spot to build from |
| Jump (on) | Jumps up one block, and straight over holes: 1 block at walking speed, up to 3 when sprinting. It only jumps when missing it would cost a few hearts at most. Off: only walking, swimming and bridges |
| Support (off) | Pick a block to turn it on. Floating parts get one shared row of it, sand gets a block below it, and when there is no other way it climbs on these blocks or builds a bridge. To save blocks it may then also drop up to 6 blocks, which costs up to 1.5 hearts, but not below 7 hearts of health. You remove the supports yourself |
| Speed potion (off) | Drinks a speed potion from your inventory when you have no speed effect. It does not buy any |

It swims across water. If it falls or gets pushed, it looks for a new way from there.

### Easy place

One switch in the menu (`B`), off until you turn it on.

**In a build,** Auto and Printer then also place the blocks that they cannot face themselves, such as an upside-down piston on the ground. When the normal view already turns a block right, they click it the normal way. With the switch off, these blocks are left out and the message at the end says so.

**With another easy place mod:** leave Easy place off and turn on **Place without Easy place**. AutoBuild then makes a normal right click for these blocks and leaves the turning to the other mod. It stands still, does not crouch, keeps its camera and the item in its hand, and only goes on when the server has put the block there. If nothing turns the block, it ends up facing the wrong way, and you have to break it yourself.

**While no build is running,** your own clicks follow the schematic. Click where the block belongs, as you always do:

- **Right item:** it takes the item from your inventory at once, without opening it. If the item is not in your hotbar, stand still for the click.
- **Right direction:** pistons, observers, dispensers, stairs, repeaters, signs and all others turn the way the schematic has them, wherever you look. Your camera stays still. Hoppers go where you click them.
- **Settings:** repeater delay, comparator mode, notes, levers and open doors, gates and trapdoors are set right after placing. A planned water block or waterlogging takes your water bucket. When you open a crafter, its slots are closed as planned.
- **Chests and other blocks that open:** it crouches for you when something belongs against them. If nothing does, they open as usual.
- **Mistakes:** clicks that would place something the schematic does not have there are refused. So are clicks on a repeater or door that is already right.

**Crouch** to place by hand: it still takes the right item, but refuses and turns nothing. Food, pearls, bows and the like work as always. Only the parts of the schematic that Litematica shows count.

Where you click still matters for blocks that depend on it: logs, top slabs, upside-down stairs, torches, ladders. If no view gives the right block for your click, the mod says so. Click another side or half then.

**What the server sees.** A block that your own view already turns right is clicked at once, like any other. For the rest, the steps are those of the Pawly client's "block facing bypass":

1. You stand still. Your walking keys pause until the click is done, and nothing happens while you still slide or fall.
2. The server is told that you look at the block you clicked, and one tick later that you look the way the new block needs.
3. One tick after that (four for sideways pistons, observers and the like, because the server turns your head later than your view), your hotbar changes to another slot and back, and the click is sent.
4. The server is told that you look at the clicked block again, and then your real view.

It all takes about 0.2 to 0.3 seconds. The code is written anew, only the steps are Pawly's. An anti-cheat may still take the block back or flag you, also because the camera turns at once. In single player it does not matter.

### Food, supplies and homes

All of this is **off** until you turn it on in the menu (`B`), because it spends your in-game money or replaces homes. It follows the DonutSMP menus.

| Option | What happens |
|---|---|
| Auto eat: Steak or Golden carrots | Eats at 7 of 10 food bars or less. When you have none, it types `/ah steak stack` or `/ah golden carrot stack` and clicks the biggest listing with a fair price. With Give commands, or in single player, it uses `/give` |
| Supplies: DonutSMP or Hugo SMP | Missing blocks: first `/order` > Your Orders > Edit Order > Collect Items (Use orders), then `/ah <block> stack`, and `/ah <block>` when no page has whole stacks |
| Supplies: Give commands | Missing blocks and food with `/give`, in whole stacks |
| In single player | There is no `/ah`, `/order`, `/sell` or `/home`, so it uses `/give` and `/tp`, whatever you picked. The world needs cheats turned on |
| How much it gets | Only what the unfinished blocks near you on the current layer need, up to about 10 blocks farther away than the nearest one, in whole stacks. It goes shopping as soon as it has nothing left for the blocks around you. Nothing is bought for the other end of the layer or for the next layers before it gets there |
| Smart inventory (on) | Once it is shopping, it goes on until everything for the blocks around you is there or the inventory is full. The auction house stays open for that: it buys again from the same list, and types `/ah` again only for another item, when the list has nothing more that fits, or when the server closed it. With Use /sell it also makes the room for that first |
| Use /sell (off) | When the inventory needs space: opens `/sell`, puts in every stack that the build does not need, such as empty buckets, and presses the lime or green glass pane, in whatever slot it is. **This cannot be undone.** It keeps tools, armor, food, potions, pearls, totems, shulker boxes, valuables, rare, named and enchanted items, everything the build still needs (also for spots that have a wrong block now), and the support block |
| Order delay (on) | Waits 500 to 1000 ms on each of the pages Orders, Your Orders, Edit Order and Collect Items before it clicks. You can set another range. Off: only the short Open inv. wait |
| Next page (on) | When a page of `/ah` has nothing it can buy, it clicks the arrow at the bottom right and looks at the next page, up to 10 pages for each search. That takes about 3 seconds per page. Off: only the first page |
| Price limit, Buy limit | A listing is skipped when it costs more per item than the cheapest one times the price limit, or more than the buy limit in total. The cheapest one is the cheapest that it saw since it typed `/ah`, on the pages up to this one |
| Block family | If gray concrete is above the buy limit, it buys the first colour from `/ah concrete` that fits the limits. The build then differs from the schematic |
| Use home, Use backup home | On each layer: `/delhome N` and `/sethome N`. **This replaces the homes with these numbers.** Give commands uses `/tp` instead |
| Layer failsafe, Layer fall Y | When your feet are more than 2 blocks below the layer: stand still and `/home N`. The backup is next if that fails, if returning 3 times does not help, or if you suffocate |
| Webhook | Sends the mod's messages to your Discord webhook, without coordinates. The address is saved as plain text in `config/autobuild.json`, so do not share that file |
| Debug | Writes commands, menus and prices to the game log |

**Names:** `/ah` always gets the game's own English item names. Resource packs with colored or changed names and other languages make no difference.

**Prices** are read from the listing's lore: one line that is only a price, like `$ 31.2K` (K, M, B and T work). A listing without exactly one such line is never bought. The price is for the whole stack. If a confirm page shows a higher price or another item, it stops. If a bought item does not arrive in 10 seconds, it does not buy that item again until you pause and resume. If no confirm page opens on a server that had one before, somebody else was faster: nothing was paid, and it searches again.

**Orders:** on the Edit Order page it presses the chest, in whatever slot it is.

**Menus:** closing Collect Items closes everything. Closing Your Orders makes the server open the Orders page again, so the mod waits for that page and closes it too. Building goes on only when no menu is left. This also happens when you start or resume. Menus that you open yourself during a build are never closed: the build waits for you. The only exception is an auction or orders page within 30 seconds after the mod used one, or after start or resume.

There is no `/shop`.

### Away from the keyboard

| Option | What happens |
|---|---|
| Background (on) | The build goes on when the game window is not in front. Normally the game would open its pause menu |
| AFK performance (on), AFK FPS cap (15) | Fewer frames per second while it builds and the window is in the background, or after 30 seconds without a key or the mouse |

Both change the game's own settings only while a build runs, and put them back afterwards.

### What the messages mean

| Message | What to do |
|---|---|
| Stand inside an enabled schematic placement first | Walk into the schematic box. It tries again every 2 seconds |
| You are inside multiple overlapping schematics | The mod cannot choose for you. Move to a part that only one placement covers, or disable the others in Litematica |
| Missing 12 Oak Planks | Get the items. It goes on by itself |
| ... has no block next to it to click on | Place any block next to it and press `H`, or choose a Support block |
| ... needs a supporting block first | A torch needs a wall, a lantern needs a ceiling, sand needs a floor |
| ... needs Easy place to face the right way | Turn on [Easy place](#easy-place) in the menu and press `H`, or Place without Easy place if another mod turns blocks, or give it a place to stand as in the next section |
| ... needs a place to stand from where it faces the right way | See the next section. Build a step or a platform, then press `H` |
| ... needs a block on its east or west side to click on | A sideways log copies the face it is placed on. Put a block there first |
| ... needs a block beside or above it, because it hangs from the top | Same for upside-down stairs, top slabs and top trapdoors |
| ... cannot be reached on foot | Turn on Jump, choose a Support block, or build a stair yourself |
| The /sell menu has no green glass pane | This server's menu is different. Nothing was put in |
| Could not get ...: none for sale | Nothing fits on the pages it looked at. It tries again after 30 seconds |
| Could not get ...: /give did not work | You need operator rights, or cheats in single player |
| Could not get ...: /ah opened no auction house | This server may not have `/ah`. It tries again after 5 minutes |
| Could not get ...: every listing is above your buy limit | Raise the buy limit, or turn on Block family |
| Could not get ...: other players were faster | Three listings in a row were gone. It tries again after 30 seconds |
| Could not get ...: the item did not arrive | Check what happened, then press `H` twice |
| Your inventory is full | Make room, or turn on Use /sell. Buying needs one empty slot |
| No home brought you back | Walk back and press `H` |
| Supports to remove: N | The mod placed them to build something that floats. Break them yourself |
| Different in the world: N | The mod never breaks blocks. Remove them yourself |
| The server undid the last 3 blocks | The area may be protected, or automation is blocked. If another mod turns your blocks, raise Confirm block placed. If items look gone afterwards, move a stack in your inventory: the server then sends the real contents |
| Turn off Easy Place in Litematica first | Litematica's own Easy Place changes what a click does |
| This block does not fit with this click | Click another side or half of a block, or something is in the way. See [Easy place](#easy-place) |
| The schematic has nothing to place here | Easy place refused the click. Crouch to do it anyway, or turn it off |
| The server turned this block another way | The turn and the click reached the server at the same moment, which can happen on a very slow server. Break it and click again |
| Stand still on the ground to place this block | You were falling, sliding or pushed for 2 seconds. Click again when you stand |
| Stop walking to take ... out of your inventory | The item is not in your hotbar. Stand still for the click, or put it in the hotbar |
| The server took this block back | You may not be allowed to build there, or the server only takes clicks on what you really look at. Then stand and look so that the block turns right by itself |

## How blocks get the right direction

The mod does not guess from your yaw. For every block it tries the spots you can really see and click, turns the player to that spot in a simulation, and asks Minecraft's own placement code what would come out. It only clicks when the answer matches the schematic. Right before the click it checks again with the real crosshair. Afterwards it checks what the server kept.

With [Easy place](#easy-place) on, the first three kinds below are turned from any spot that can click them. Without it, some blocks need a certain place to stand:

- **Piston, dispenser, barrel facing up:** you look down at it. Facing down: you must stand below and look up.
- **Observer:** the other way round. Its face points where you look.
- **Stairs, furnaces, repeaters, doors:** depends on the side you stand on. Upside-down stairs and top slabs need a click on the upper half of a neighbour or on a ceiling.
- **Logs, wall torches, buttons, hoppers, ladders:** depends on the clicked face, so that neighbour must exist.

In Auto mode it walks to such a place if there is one.

Turns speed up, slow down and bend a little. For a block that has a direction, such as a piston, the camera is there at once, without any steps in between, unless you turn Flick off. Click spots, walking lines and pauses vary. The camera never stops at exactly 0, 90, 180 or 270 degrees, or straight up or down. Every click is still checked first, so this does not cost accuracy.

## Limits

- It cannot fly, climb ladders or vines, open doors, or jump diagonally or over more than 3 blocks. If it cannot get somewhere, it stops with a message.
- It does not build while it swims.
- It never breaks blocks, not even wrong ones.
- Place these by hand: water, lava, fire, lily pads, plants in pots, filled cauldrons, farmland. Text on signs and items in chests are not copied.
- What neighbours decide is not checked: fence connections, stair corners, which way a rail runs, redstone power.
- It does not open chests or shulker boxes. It looks at the first 10 pages of `/ah`, and only at the first page of your orders.
- The menus and commands were tested on a test server that copies the DonutSMP menus from screenshots, not on the real server.
- It builds every layer from the one you stand on up and ignores Litematica's render layers.
- A server can refuse any placement. No client mod can force it.

## Settings

`config/autobuild.json`, or the menu. Hover an option for help. Values outside the limits are corrected and broken values go back to the default.

- **Type a value:** click the number, type, press Enter. Red means it is not a number inside the limits, and then nothing changes. Hover the option to see the limits. The slider moves in bigger steps.
- **Hidden options:** an option that belongs to a switch only shows while that switch is on.
- **Directional blocks** are all that have a direction: pistons, observers, stairs and rails, but also logs and slabs. The next options are about them, with Easy place, with another mod and without both.
- **Placement stability:** in Auto, you stand still and do not crouch while a directional block is placed. The click waits until you stood still for a whole tick. It only crouches there when the block cannot be placed otherwise: on a chest or another block that would open, for a chest that must not join the one next to it, or when no spot works while standing.
- **Confirm block placed (ms):** after a directional block, it waits until the server has put it there, for this long plus your ping at most, and goes on at once when it stands. If it is not there by then, it tries again. After three misses in a row, Stop on ghost blocks pauses the build. Raise the value if another mod needs longer.
- **Directional delay:** off until you turn it on. Then the slider below it sets the wait after a block that turns with your view, instead of Place delay: pistons, observers, dispensers, stairs, repeaters, rails and so on, with Easy place, with another mod and without both. Slabs, logs and hoppers keep Place delay. The next click never comes before the server has put the block there, so a very short delay can take longer than you set.
- **Flick:** the camera is at a directional block at once. Off: it turns there at the aim speed.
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
| `Team` | Who does which part of a layer, and the colors |
| `PathSearch`, `WorldGround`, `Walker` | Finding a way, then walking, sprinting, swimming and jumping |
| `EasyPlace`, `mixin/` | Your own clicks, checked against the schematic, and the view that the server is told for them |
| `Aim`, `Keys`, `Stock` | Camera, keys, inventory |
| `Supplier`, `Market`, `Junk` | Orders, auction house and `/sell`, prices, what may be sold |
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
- The letters in the menu and the status cards are [Inter](https://github.com/rsms/inter), cut down to Latin letters. It is under the SIL Open Font License 1.1, which is in the jar as `assets/autobuild/font/ofl.txt`. Other letters use the font of the game.
