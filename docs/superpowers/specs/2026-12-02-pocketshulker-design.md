# PocketShulker design

**Status:** approved 2026-12-02
**Target:** Paper 26.3 (`26.3.build.273-stable`), Java 25, Paper only (`paper-plugin.yml`), Folia not supported.

## Goal

A player opens a shulker box item in their hand by right-clicking air, and uses it as if it were
placed. The box must not be a way to duplicate items: not by any click, packet, disconnect, death,
crash, or by a way out of the hand that nobody thought of. And it must stay simple.

## The idea: the box is empty while it is open

When a box is opened, its contents are taken out of the item and live only in the open view. The
item stays where it is, empty, carrying a session tag. When the session ends, the contents go back
into the tagged box. While the box is open, the view's contents are copied every tick into the
player's own persistent data, which is saved in the same file and at the same moment as their
inventory.

Two questions decided this over the alternatives:

- **What happens when the box leaves its slot by a path nobody listed?** (An item frame, an admin
  inventory editor, a mechanic added in a future version.) Here, the box that leaves is empty, so
  there is never a second copy of the contents. The worst case is the fallback: the contents go
  into the player's inventory instead of into the box.
- **What does a rollback to the last player-data save look like mid-session?** (A crash.) The
  contents are saved atomically with the inventory, so whatever save is restored, the box tag, the
  player's inventory and the escrowed contents agree.

### Alternatives considered

- **Keep the contents in the item and resync it after each click.** This was the old plugin's
  approach. It keeps two live copies, the item and the view, and is safe only if every path that
  can take the item out of the hand is blocked first. Each new path is a new dupe, and the old
  plugin's history is a series of patches to that list. Rejected.
- **Empty the box while it is open, but keep no copy in player data.** Simpler by one class, but a
  crash while a box is open loses its contents. Rejected. Loss is not a dupe, but losing a full
  box to a crash is not acceptable either.
- **Escrow to a plugin file instead of player data.** The file and the player data file are saved
  at different moments, so a rollback can restore one without the other: a dupe or a loss.
  Rejected.

## Behaviour

### Opening

A player opens a box when all of these hold:

- the event is a right-click on air (`Action.RIGHT_CLICK_AIR`), and the item in the hand the event
  names is in `Tag.SHULKER_BOXES`. Right-clicking a block still places the box, as in vanilla;
- the player has `pocketshulker.use` (default `true`);
- the player has no open session;
- the player has no escrow left behind by a crash (see Recovery). This cannot normally happen,
  because recovery runs on join; the check makes the order not matter;
- the box is not locked: its block state is `Lockable` and `isLocked()` is false. Paper 26.3's
  data component API does not expose `minecraft:lock`, so it is read through `BlockStateMeta`;
- the box has no `CONTAINER_LOOT` component. A box whose loot has not been rolled is refused,
  rather than reimplementing vanilla's loot unpacking.

`PlayerInteractEvent` for right-clicking air arrives already cancelled, so the handler does not
use `ignoreCancelled`. It checks `useItemInHand() != Event.Result.DENY` instead, so another plugin
can still veto it. When the box opens, the event is cancelled.

Opening, in this order:

1. Read the contents from the item's `CONTAINER` component, keeping each item's slot index.
2. Make a session id (`UUID.randomUUID()`).
3. On the item: remove the `CONTAINER` component, add the item tag `pocketshulker:session` with
   the session id, and put the item back in the same hand.
4. Write the escrow (session id and contents) to the player's PDC.
5. Create the view: `Bukkit.createInventory(holder, InventoryType.SHULKER_BOX, title)`, where
   `holder` is a new `BoxView`, a private holder that marks the inventory as a box window. The title is
   the item's `CUSTOM_NAME` if set, otherwise `Component.translatable("container.shulkerBox")`.
   Then set its contents.
6. Register the session.
7. `player.openInventory(view)`. If the open fails (another plugin cancelled `InventoryOpenEvent`
   and the player's open view is not ours), end the session immediately, which puts everything
   back.

The plugin creates the view, and Paper backs it with a vanilla `ShulkerBoxMenu`, which refuses
shulker boxes. Nesting a box in a box is prevented by vanilla. Verified on 26.3 build 273, by
click and by shift-click.

### While open

- **Escrow sync.** A task runs every tick on the main thread. A click or drag by a player with a
  box open marks their window changed. For each changed window, the task compares every slot with
  what was last escrowed, and writes only the slots that differ, each under a key of its own.
  This was first written to rewrite all 27 slots every tick, unconditionally. Measured: ten
  players holding boxes of full writable books (about 2.7 MB each) open cost 160 ms a tick.
  With per-slot writes of changed windows only, the same test costs nothing measurable, and a
  client clicking every tick to force work costs about 1 ms.
- **Open cooldown.** Opening escrows every slot once. A player can open a box at most once every
  10 ticks. Measured: three clients opening and closing boxes of full books as fast as they could
  cost 52 ms a tick; with the cooldown, about 5 ms above idle, which is mostly the window traffic
  vanilla also sends for a placed box. Half a second is quicker than anyone reopens a box by hand.
- **Locks.** None of these is needed to prevent a dupe; that is what emptying the box is for. They
  keep normal play from ever reaching the fallback. While a player has a session:
  - `InventoryClickEvent` is cancelled when the click would move the tagged box: the clicked item is
    the box, the cursor holds it, a `NUMBER_KEY` click's hotbar item is the box, or a
    `SWAP_OFFHAND` click while the box is in the off hand. The decision is a pure static method,
    so it can be unit-tested;
  - `InventoryDragEvent` is cancelled when the dragged cursor item is the box;
  - `PlayerDropItemEvent` is cancelled when the dropped item is the box;
  - `PlayerSwapHandItemsEvent`, `PlayerItemHeldEvent`, `PlayerInteractEvent` and
    `PlayerInteractEntityEvent` are cancelled outright. They only arrive while a container is open
    from a modified client or through raw packets, and cancelling `PlayerInteractEvent` also stops
    the box being placed as a block;
  - `PlayerPickItemEvent` is cancelled outright: pick block and pick entity move hotbar items
    server-side through this event alone.
- **Window guards.** Unlike the locks, these follow the window, not the session: a `BoxView`
  window is recognised by its holder even after its session has ended.
  - `InventoryOpenEvent` for a box window is cancelled unless it is that player's live session
    opening it, so another plugin cannot show a box window to a second player, and a retired
    window cannot be reopened.
  - `InventoryClickEvent` and `InventoryDragEvent` into a box window with no live session are
    cancelled, so nothing put into a retired window is lost with it.

  Prompted by `ParadauxIO/hibernia-framework@25e42d6`, which fixed item extraction from menu
  windows whose protection was tied to a session the window outlived.

### Ending a session

A session ends exactly once. It is removed from the registry before anything else happens, so a
second trigger (for example close after death) finds nothing to do. That one rule is what makes
the order of server events not matter.

Ending a session **moves** the contents out of the window, leaving it empty, rather than copying
them. A session can end while its window stays open: a death that another plugin cancels after
PocketShulker handled it. With the contents copied, that window still held them while they were
already back in the box, and taking them out duplicated them; a live test reproduced it (256
items counted of 192) before the fix.

| Trigger | Where the contents go |
| --- | --- |
| `InventoryCloseEvent` for the session's view (any reason: close, quit, kick, another inventory opened, death after the death event) | **Restore** into the player's inventory |
| `PlayerDeathEvent` | **Restore** into the death drops, or into the kept items under `keepInventory` |
| `PlayerQuitEvent` with the session still registered | **Restore**. A fallback: on 26.3 close fires before quit |
| Plugin disable | `closeInventory()` for each session's player, which ends it through the close event; then a direct restore for anything left |

**Restore**, given the session id, the contents and where to look:

1. Find every item, in the places looked at, that carries this session's tag.
2. Into the first of them whose `CONTAINER` is empty, write the contents. Leave the component
   unset when every slot is empty, so a box that was new stays without one.
3. Remove the tag from all of them. Two tagged items can exist only through creative-mode
   cloning, and the clone stays empty.
4. If none was found, add the contents to the player's inventory with `addItem`. Drop what does
   not fit at the player's location. On death, add it to the drops list instead.
5. Clear the player's escrow.

Where to look:

- **Inventory:** every slot of `PlayerInventory` by index, including armour and off hand, through
  `getItem(i)` and `setItem(i, item)`, plus the cursor.
- **Death:** `PlayerDeathEvent.getDrops()`, and `getItemsToKeep()` when `getKeepInventory()` is
  true.

**Why death is handled in the death event.** On 26.3 build 273, `PlayerDeathEvent` fires first,
with the view still open and the drops already copied out of the inventory. The close event fires
afterwards, while the inventory still holds items that are about to be cleared. Restoring on close
after a death would write the contents into an inventory that is then wiped, and they would be
lost. Observed with a probe plugin. A live test pins it.

**Why quit can rely on the close event.** On 26.3 build 273, close fires before quit, and a PDC
write made in the close handler is in the saved player data after rejoining. The restored box is
therefore what gets saved. Observed with a probe plugin. A live test pins it.

### Recovery

On `PlayerJoinEvent`, if the player has an escrow, a previous session never ended: the server
crashed or was killed while a box was open. Restore it, looking in the inventory, which is
exactly the close path.

### No residue

After a session ends normally, the box is exactly what it was, plus whatever the player changed
inside it. The tag is removed, and an emptied PDC must leave no empty `custom_data` behind. A live
test compares item components before and after for a new box, a named box and a full box. A tag
remains only in two cases. If a crash happened while the box was open, recovery removes it on
join. If the box left the player's inventory by an unlisted path, it is removed the next time
that box is opened. In both cases the tag is inert and the box holds no contents.

## Architecture

Package `com.minecraftcitiesnetwork.pocketshulker`. It is one feature, so there are no
subpackages.

| Type | Kind | Responsibility |
| --- | --- | --- |
| `PocketShulkerPlugin` | `JavaPlugin` | Wiring: keys, `BoxSessions`, the listener, the sync task. `onDisable` ends every session. |
| `BoxItems` | `final` utility | On an item: `isOpenable`, `contents`, `setContents`, `sessionTag`, `setSessionTag`, `clearSessionTag`. |
| `Escrow` | `final` class over a `NamespacedKey` pair | On a player's PDC: `write(player, id, contents)`, `read(player)` returning a nullable `Escrow.Entry`, `clear(player)`. Contents are `ItemStack.serializeItemsAsBytes`. |
| `Session` | record | `(UUID id, UUID player, Inventory view, ItemStack[] escrowed)`: `escrowed` is what was last written to the escrow per slot |
| `BoxView` | `InventoryHolder` | Marks a box window, so the window guards recognise it after its session ends |
| `Sessions` | `final` class | The registry: `start(Session)` returns false if one exists; `end(UUID player)` removes and returns it, `null` the second time; `get`; `all`. No Bukkit calls, so it is unit-tested. |
| `BoxSessions` | `final` class | `open(Player, EquipmentSlot)`, `syncAll()`, `endOnClose(Player)`, `endOnDeath(PlayerDeathEvent)`, `recover(Player)`, `endAll()`. Holds the restore rules. |
| `PocketShulkerListener` | `Listener` | Reads events, calls `BoxSessions`, applies the locks. `static boolean movesBox(...)` is the pure click decision. |

Only the plugin class uses `Bukkit` or `getServer()`. Everything else gets what it needs through
its constructor: the `Logger`, the `NamespacedKey`s, and `Sessions`.

### Data

- Item tag: `pocketshulker:session`, `STRING`, the session id.
- Player escrow: `pocketshulker:escrow_session`, `STRING`, and `pocketshulker:escrow_slot_0` to
  `escrow_slot_26`, `BYTE_ARRAY` (`ItemStack.serializeAsBytes`), present only for non-empty slots.
  The session key is written first on open and removed with the slots on clear.

### Logging

- **Fallback restore** (no tagged box found): `WARNING`, naming the player and the session id.
  This is the signal that something took a box out by an unlisted path.
- **Recovery on join:** `WARNING`. A crash happened mid-session.
- Nothing logged on the normal path.

## Conventions that apply

- `code-style`: imports, nullability annotations, records, constructor wiring, the plugin logger,
  Checkstyle and `.editorconfig`.
- `testing` and `live-server-testing`: both requested.
- `threading`: everything runs on the main thread, including the sync task. There is no IO apart
  from PDC writes, which are in memory.
- `commands`: only the test-only companion plugin has commands. PocketShulker has none.
- Not applicable: `configuration` (no config), `localisation` (no player-facing text), `database`,
  `currency`, `modules`. `release` only for the version in `gradle.properties`.

The permission node is `pocketshulker.use`, default `true`, declared with a description.

## Build

A single Gradle project, from the playbook's single-project template:

- a `buildSrc` convention `pocketshulker-conventions`, all versions in `gradle/libs.versions.toml`,
  the version in `gradle.properties`, Checkstyle and `.editorconfig`, `run-paper`;
- Gradle 9.6.1, as in Families, where plugwright 3.0.0 is proven;
- no Shadow and no relocation convention: nothing is bundled. The playbook's relocation rule exists
  for bundled libraries, and there are none.

Live-server tests live in the same project. This is a departure from Families, which uses an `e2e`
module, mainly because its server needs a newer Java than its build does. Here both are on 25.

## Testing

### Live-server tier: plugwright

From Families: `LocalMode` at 26.3; the Paper build pinned in the catalog and checked by sha256
(plugwright alone downloads the oldest 26.3 build, an alpha); the whitelist forced off;
ViaVersion and ViaBackwards on the server; and a runner plugin that connects bots as 26.1 clients
and sends `tick_end` after each movement packet, because 26.3 kicks clients that do not.
Spiked on 2026-12-02: a 26.1 bot and a 1.21.11 bot joined 26.3 build 273, and window clicks and
raw packets reached the server. Ports 25865 and 25875, so the tests do not collide with Families'
test server.

**Companion plugin** (test only, source set `e2ePlugin`, staged into the test server, never
shipped). Commands, answered over RCON in plain text:

- `pst count <player> <marker>` counts items whose `custom_data` has `pst:"<marker>"`, wherever
  they are: the player's inventory and cursor, their open top inventory, their ender chest, and
  item entities in every world. Items inside shulker `CONTAINER` and `BUNDLE_CONTENTS` components
  are counted recursively. This is the **conservation oracle**.
- `pst box <player> <slot>` prints the contents of the box in that inventory slot, as
  `slot:material:count` entries, and whether it carries the session tag.
- `pst escrow <player>` reports whether the player has an escrow.
- `pst openchest <player>` opens a plugin chest inventory over whatever is open.
- `pst halt` calls `Runtime.getRuntime().halt(1)`: a crash, with no save and no shutdown hooks.

**Rule for every dupe spec:** mark the test items with a fresh marker, take `count` before, run
the action, wait for the server, take `count` after, and the two must be equal. Each spec also
checks where the contents ended up (`pst box`). Creative mode is excluded, because a creative
client can create items legitimately.

Spec files under `src/test/e2e/tests/`:

- `basics.spec.ts`: open, put in, take out, close, reopen; opened from either hand; the title is
  the custom name; no residue (components identical) for a new box, a named box and a full box;
  refused boxes (locked, unrolled loot, no permission); right-clicking a block places the box.
- `clicks.spec.ts`: every click mode, 0 to 6, against the open box and against its contents:
  pickup, shift, number key into and out of the box's slot, off-hand swap (button 40), clone,
  throw (Q and Ctrl+Q, inside and outside the window), drag, double-click collect; and nesting a
  box in a box.
- `packets.spec.ts`: raw packets while a box is open: drop item, swap hands, held slot change,
  use item, use item on a block, interact with an entity (an item frame and an armour stand),
  a second open, window clicks with a stale window id and a stale state id, and a click after
  close. Cheat-client cases too: a burst of 100 clicks with no waiting, 20 open requests in a
  row, a click whose carried item and changed slots are forged, slot numbers out of range, and
  a close for a window that was never opened. The server's inventory code is authoritative and
  the contents exist in one place only, so a desynced client can only confuse its own display.
  These tests check that this holds.
- `endings.spec.ts`: close; quit; quit in the same tick as a click; kick; death with and without
  `keepInventory`; another inventory forced open; teleport and world change; gamemode change; the
  plugin disabled through server stop and start.
- `edges.spec.ts`: a full inventory on the fallback restore; the box removed by `/clear` and by
  `/item replace` while open; bundles inside the box; two players at once; 50 open, move, close
  cycles in a row.
- `races.spec.ts`: packets racing a death, a disconnect, a second login and Paper's spam kick; a
  window never closed; and the races again at 2 ticks per second.
- Crash and stop, `./gradlew crashTest` (`src/test/e2e/crash/crash-test.mjs`). Plugwright cannot
  restart its server within a run, so a script drives the same staged server directory. Four
  cases, each followed by a restart and a rejoin:
  - a crash (`pst halt`) after a save;
  - a crash after moves that were never saved;
  - a crash with the box open since before the save;
  - a real `stop` with the box open.

  Each checks that every marked item exists once, the box is whole and untagged, and no escrow
  is left. With escrow writes disabled, the three crash cases lose the contents, which shows
  the cases test the escrow.

### Research-derived cases

On 2026-12-02 a sourced survey covered other portable-shulker and backpack plugins' dupe fixes
(BetterShulkerBoxes and its rewrite, KrazyShulkers, ShulkerPacks, AxShulkers, Minepacks,
UltimateInventory, OpenShulk), hacked-client modules (Meteor, LiquidBounce), the Paper and
Mojang bug trackers, and the 2b2t dupe history. Each technique that can reach this design has a
test in the plan, Tasks 6 to 8. The ones that changed the design or the code:

- **Items past slot 26** (the component allows up to 255): opening would have lost them. Such
  boxes are refused.
- **Stacked boxes** (`max_stack_size`): writing contents back into a stack of N duplicates them
  N times. Such stacks were already refused, and a test pins it.
- **Pick block / pick entity** (server-side since 1.21.4): moves hotbar items through
  `PlayerPickItemEvent`, which no other lock covered. Now cancelled while a box is open.
- **Teleports no longer close windows** (Paper, since 1.21.10): the session survives a world
  change and ends at the next close. Tested through portals, pearls and `/tp`.

The ones that cannot reach this design: dispenser, hopper and Folia exploits (a box only opens
from the hand, and Folia is not supported); chunk- and entity-backed dupes (the view is not
world-backed); the trident stale-reference dupe (the box is found by its tag, never by
reference).

### Research, second pass: plugin-made windows

A second survey covered the bugs GUI and menu frameworks fixed in plugin-created inventories:
Hibernia, InventoryFramework, InvUI, AnvilGUI, triumph-gui, SmartInvs, canvas, FastInv,
obliviate-invs, and Geyser's container translation. Tests are in `windows.spec.ts` and
`edges.spec.ts`. Results:

| Gap | Result |
| --- | --- |
| A session ending while its window stays open (a death another plugin cancels after us) | **Dupe found and fixed.** Ending a session now moves the contents out of the window. |
| Clicks into a window whose session ended | **Loss found and fixed.** Such windows refuse clicks and drags. |
| Opening a box window for another player | **Fixed.** Only a window's own session may open it. |
| Another box carrying a malformed session tag | **Dupe found and fixed.** The tag reader threw part way through a restore, leaving the escrow to be handed out again on join. It now treats anything that is not a session id as no tag. |
| A failure part way through opening | **Fixed.** Opening is all or nothing: on any exception, the original box is put back and the escrow cleared. |
| Another plugin closing the window inside a drag, before or after us | Tested; nothing lost. Predicted from Paper's code, not borne out on the server. |
| An admin taking the box out through an inventory viewer (OpenInv style) | Tested. The admin gets the empty box; the contents stay with the player. |
| Creative slot writes while a box is open | Tested. Refused before PocketShulker's lock is reached. |

### Scale

`scale.spec.ts`, last in the run:
- Ten boxes of full books held open.
- Three clients opening and closing them as fast as they can.
- Three clients clicking every tick.

Each must stay within 10 ms of the same server idle.

The last test is 150 players, each with a box in hand and an identical box placed in front of
them, looping open, move two stacks out and back, close. It compares **server time per cycle**:
the tick time above idle, divided by the cycles completed per tick in the same 5-second window.
Order: a warm-up of both, then placed, portable, portable, placed, with idle measured before
and after. Portable must be no more than 25% above placed per cycle.

Why per cycle and in that order. The first version compared raw tick time, placed first. It
showed portable far cheaper (15.5 ms against 45.5 ms in one run), and both of its biases were
real: the placed phase ran on a server still settling after 150 joins, and the bots completed
about twice as many portable cycles as placed ones (opening a placed block is slower for them),
so the two phases did not do the same work. Measured on 2026-12-02 with the corrected test (one
machine running the server and every bot):

| Run | Idle | Placed, per cycle | Portable, per cycle |
| --- | --- | --- | --- |
| 1 | 7.7 ms | 1.53 ms (~297 cycles per 5 s) | 0.83 ms (~608 cycles) |
| 2 | 8.1 ms | 0.89 ms (~292 cycles) | 0.64 ms (~609 cycles) |

Portable comes out cheaper per cycle. A likely reason, not profiled: a placed box makes the
server do work a portable one does not. It broadcasts a block event and a sound to every nearby
player on each open and close. It ticks the lid's progress, pushing entities out of its path while
it moves. It sends neighbour updates and a container game event. Drawing the lid and playing the
sound happen on the clients. Per-cycle figures swing by about half between runs, so the test
claims only "no worse than placed".

A player without a box open costs one map lookup per event.

### Unit tier: JUnit 5

Thin, by necessity: `ItemStack` needs a running server, and MockBukkit is not used.

- `PluginDescriptorTest`: the main class, version expansion, and the permission declared with a
  default and a description.
- `SessionsTest`: one session per player, ending is once only, `all` reflects what is open. The
  `Inventory` in a session is a Mockito mock, because the interface is too large to fake.
- `MovesBoxTest`: the click decision for every `ClickType` against each place the box can be.

## Error handling

- Opening throws nothing to the player. A box that cannot be opened is simply not opened, and the
  click does what vanilla does.
- No exception is caught on the restore path. If one were thrown mid-restore, the escrow is still
  in place and the next join recovers it. Escrow is cleared last for exactly this reason.

## Known limitations

- **A save between a click and the next tick, then a crash.** The escrow is brought up to date
  at the start of the tick after a click, because a click event fires before the click is applied
  and Paper has no event after it. Autosave runs inside a tick, after that sync, so it never sees
  a stale escrow. A save requested between ticks can: the console's `save-all`, or another plugin
  calling `Player#saveData()`, landing after a click and before the next tick. If the server then
  crashes before the next save, recovery restores the escrow as it was one click earlier, which
  duplicates or loses that one click's items. It needs a between-ticks save and a crash in the
  same tick. Paper has no player-save event to sync on, so this is accepted rather than closed.
- **Creative players: a refused slot write leaves the window's close unanswered.** After a
  creative client's slot write is refused while a box is open, the server no longer acts on that
  client's close packet for the box's window (observed through ViaBackwards with a 26.1 bot;
  whether a 26.3 client sees the same is not established). The session stays open, with the
  contents safe in the window and the escrow, until it ends some other way: quit, death,
  another inventory opening, plugin disable. Nothing is duplicated or lost; tested.
- **Change tracking assumes only clicks and drags change a window.** That holds for a player's
  own view of a plugin-created inventory: nothing else in vanilla can reach it. If another
  plugin wrote into the view directly, the escrow would lag until the player's next click. That
  matters only if the server crashes in between, and then the crash restores the escrow, not
  the other plugin's write.
- **Tick order at autosave.** The escrow sync runs at the start of a tick, through the scheduler
  heartbeat, and packets are handled between ticks. So a click's result should reach the escrow
  before that tick's autosave. Not observed. If it were wrong, a crash right after an autosave
  that fell between a click and the next sync could roll the escrow back one click. Accepted: it
  needs a crash at one exact tick.
- **Creative mode** is out of scope for conservation. A creative client can create any item.
- **Bots are not 26.3 clients.** They speak 26.1 through ViaBackwards. Server-side logic is what is
  under test, but a translation quirk could hide or cause a failure that a real 26.3 client would
  not see.
- **Inventory-sync plugins** (cross-server) must sync player PDC for crash recovery to follow the
  player. Within one server, nothing extra is needed.
- **Residual tags** remain only as described under No residue. They are inert.
- **An unrolled loot table, vanilla locks, stacks of boxes, and items past slot 26** are
  refused, not supported.
- **Admin snapshot restores.** If an inventory rollback or sync plugin puts back a snapshot
  taken before the box was opened while it is still open, the restored box is full and untagged.
  Closing then finds no tagged box and gives the contents again. That is an administrator
  rewriting the player's inventory, the same hazard as with any container; it is documented, not
  defended against.
- **Another plugin acting after PocketShulker on a death.** The death handler runs at
  `MONITOR`. A plugin that cancels the death at `MONITOR` after it cannot cause a duplicate: the
  window was emptied and refuses clicks (tested, with and without `keepInventory`). Without
  `keepInventory` the contents were written into the death drops, and whether the server keeps
  those when the death is cancelled is the server's behaviour, not verified here; at worst they
  are lost, never duplicated. A plugin that rewrites the drops after `MONITOR` is outside what
  any one plugin can coordinate.
