# PocketShulker Implementation Plan

**Goal:** A shulker box opens from the hand. While it is open the box is empty, and the contents
are escrowed in the player's data, so no click, packet, ending or crash can duplicate items.
**Spec:** `docs/superpowers/specs/2026-12-02-pocketshulker-design.md`

Conventions throughout: 4-space indent; no wildcard or static imports; `@NotNull`/`@Nullable` on
every reference parameter and return; qualified `Assertions.*`. Root package:
`com.minecraftcitiesnetwork.pocketshulker`, written `<pkg>` below, with source path
`src/main/java/com/minecraftcitiesnetwork/pocketshulker/`.

Live tests run with `TEST_TIMEOUT=90000 ./gradlew plugwrightTestLocal`, and one file with
`-PtestFiles=<name>`. Unit tests run with `./gradlew test`. Check the result counts, not only the
exit status.

---

## Task 1: Scaffold that builds

**Files:** create `settings.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`,
`buildSrc/settings.gradle.kts`, `buildSrc/build.gradle.kts`,
`buildSrc/src/main/kotlin/pocketshulker-conventions.gradle.kts`, `build.gradle.kts`,
`config/checkstyle/checkstyle.xml`, `.editorconfig`, `.gitignore`, `.gitattributes`,
`src/main/resources/paper-plugin.yml`, `<pkg>/PocketShulkerPlugin.java`, `README.md`, `CLAUDE.md`,
the Gradle wrapper (`gradle wrapper --gradle-version 9.6.1`).
**Test:** `src/test/java/.../PluginDescriptorTest.java`

- [ ] Write the files from the playbook's single-project template, with these changes:
  - group `com.minecraftcitiesnetwork`, `rootProject.name = "pocketshulker"`, jar base name
    `PocketShulker`;
  - catalog: `java = "25"`, `minecraft = "26.3"`, `paper-api = "26.3.build.273-stable"`,
    `annotations = "26.0.2-1"`, `junit = "5.13.3"`, `mockito = "5.24.0"`, `checkstyle = "14.5.0"`,
    `run-paper = "3.0.2"`;
  - no configurate, no Shadow, no relocation convention, because nothing is bundled. `buildSrc` has
    no dependencies, and `build.gradle.kts` builds the plain `jar`;
  - `testImplementation` on `mockito-core`; `testRuntimeOnly` on `paper-api`.
- [ ] `paper-plugin.yml`:
  ```yaml
  name: PocketShulker
  version: "${version}"
  main: com.minecraftcitiesnetwork.pocketshulker.PocketShulkerPlugin
  api-version: "26.3"
  description: Open shulker boxes from your hand, without duplicating anything.
  authors: [Technofied]
  permissions:
    pocketshulker.use:
      description: Open a shulker box by right-clicking the air with it.
      default: true
  ```
- [ ] Write the failing test:
  ```java
  class PluginDescriptorTest {

      private static String descriptor() throws IOException {
          try (InputStream stream = PocketShulkerPlugin.class.getResourceAsStream("/paper-plugin.yml")) {
              Assertions.assertNotNull(stream, "paper-plugin.yml is not on the classpath");
              return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
          }
      }

      @Test
      void theDescriptorNamesTheMainClassAndHasItsVersionExpanded() throws IOException {
          String descriptor = descriptor();
          Assertions.assertTrue(descriptor.contains("main: " + PocketShulkerPlugin.class.getName()));
          Assertions.assertFalse(descriptor.contains("${"), "the version placeholder was not expanded");
      }

      @Test
      void theUsePermissionIsDeclaredWithADescriptionAndATrueDefault() throws IOException {
          String descriptor = descriptor();
          Assertions.assertTrue(descriptor.contains("pocketshulker.use:"));
          Assertions.assertTrue(descriptor.matches("(?s).*pocketshulker\\.use:\\s+description: .+\\s+default: true.*"));
      }
  }
  ```
- [ ] Run `./gradlew test` and expect FAIL: no `PocketShulkerPlugin` class.
- [ ] Implement `PocketShulkerPlugin` as an empty `JavaPlugin` (`public final class`).
- [ ] Run `./gradlew test` and expect PASS (2 tests).
- [ ] Run `./gradlew build` and expect BUILD SUCCESSFUL, with `checkstyleMain` and `test` run.
- [ ] `CLAUDE.md`: the build commands, Java 25 and Paper 26.3, the one-project layout, and a
  pointer to the spec. `README.md`: what it does, the permission, the licence.
- [ ] Commit: "Scaffold the PocketShulker plugin"

## Task 2: Live-server harness and the conservation oracle

**Files:** modify `gradle/libs.versions.toml`, `build.gradle.kts`; create
`src/e2ePlugin/java/com/minecraftcitiesnetwork/pocketshulker/e2e/PocketShulkerTestPlugin.java`,
`src/e2ePlugin/resources/plugin.yml`, `src/test/e2e/` (through `plugwrightInit`),
`src/test/e2e/plugins/bots-26-1.ts`, `src/test/e2e/tests/support/boxes.ts`,
`src/test/e2e/tests/harness.spec.ts`.
**Interfaces:** commands `pst give|givebox|count|box|escrow|openchest|halt`, and TypeScript
helpers `count`, `box`, `escrow`, `giveBox`, `give`, `openBox`, `clientOf`, `until`.

- [ ] Catalog: `plugwright = "3.0.0"`, `plugwright-paper-build = "273"`,
  `plugwright-paper-sha256 = <sha256 of paper-26.3-273.jar, computed with shasum -a 256>`;
  plugin alias `plugwright`.
- [ ] `build.gradle.kts`:
  - an `e2ePlugin` source set compiled against `paper-api`, with a `Jar` task `e2ePluginJar`
    producing `PocketShulkerTest.jar`;
  - the `plugwright { }` block: `LocalMode` named `local` with `minecraftVersion` from the catalog,
    `acceptEula.set(true)`, ports 25865 and 25875, `useExternalPluginsOnly.set(true)`,
    `downloadPlugins` for ViaVersion and ViaBackwards (the Hangar URLs Families uses, at the
    current 26.3-capable versions), and `writeFiles` staging `plugins/PocketShulker.jar` from
    `jar` and `plugins/PocketShulkerTest.jar` from `e2ePluginJar`;
  - `plugins { local("bots-26-1") }`;
  - `plugwrightProvisionLocal` depends on `jar` and `e2ePluginJar`;
  - Families' `doFirst` on `plugwrightTestLocal` and `plugwrightRunServerLocal`: replace the
    server jar with the catalog build after checking its sha256, and force `white-list=false`.
- [ ] `printf '\n\n\n' | ./gradlew plugwrightInit`, then delete `tests/example.spec.ts` and the
  example runner plugin.
- [ ] `bots-26-1.ts`: Families' `bots-1-21-11.ts` with `BOT_VERSION = '26.1'`. Keep the unique
  names and the `tick_end` after movement packets.
- [ ] Companion plugin `PocketShulkerTestPlugin` (`plugin.yml` command `pst`, `depend:
  [PocketShulker]`). Every reply is one plain-text line:
  - `pst give <player> <material> <count> <marker>` gives stacks of `<material>` tagged with PDC
    `pst:marker = <marker>`. Replies `ok`.
  - `pst givebox <player> <marker> <stacks> [name]` gives a shulker box whose slots `0..stacks-1`
    each hold 64 marked diamonds, optionally with a custom name. Replies `ok`.
  - `pst count <marker>` replies `count=<n>`: the sum of amounts of marked items across every
    online player's inventory, cursor, open top inventory and ender chest; every world's `Item`
    entities, `ItemFrame` items and `LivingEntity` equipment; and every `Container` block
    entity in loaded chunks. It recurses into `DataComponentTypes.CONTAINER` and
    `DataComponentTypes.BUNDLE_CONTENTS`.
  - `pst box <player> <slot>` replies
    `tagged=<true|false> contents=[<slot>:<material>:<count>,...]` for the item in that
    inventory slot, or `none`.
  - `pst escrow <player>` replies `escrow=<true|false>`, from the PDC keys
    `pocketshulker:escrow_session`/`escrow_items`.
  - `pst openchest <player>` opens `Bukkit.createInventory(null, 27)` for the player.
  - `pst perm <player> <node> <true|false>` sets a permission through a `PermissionAttachment`
    held by the companion plugin.
  - `pst disable` and `pst enable` disable and enable PocketShulker through the plugin manager.
  - `pst halt` calls `Runtime.getRuntime().halt(1)`.
- [ ] `support/boxes.ts`:
  ```ts
  import { expect, sleep, waitUntil, type PlayerWrapper, type ServerWrapper } from '@plugwright/runner';

  let markers = 0;
  /** A marker no other test uses, so counts never mix. */
  export const marker = () => `m${Date.now().toString(36)}${(markers++).toString(36)}`;

  export async function count(server: ServerWrapper, m: string): Promise<number> {
    const reply = await server.execute(`pst count ${m}`);
    const found = /count=(\d+)/.exec(reply);
    if (!found) throw new Error(`pst count gave: ${reply}`);
    return Number(found[1]);
  }

  /** The tagged flag and contents of the box in a slot, as the server sees it. */
  export async function box(server: ServerWrapper, player: PlayerWrapper, slot: number) {
    const reply = await server.execute(`pst box ${player.username} ${slot}`);
    const found = /tagged=(true|false) contents=\[(.*)\]/.exec(reply);
    if (!found) return null;
    return { tagged: found[1] === 'true', contents: found[2] === '' ? [] : found[2].split(',') };
  }

  export async function escrow(server: ServerWrapper, player: PlayerWrapper): Promise<boolean> {
    return (await server.execute(`pst escrow ${player.username}`)).includes('escrow=true');
  }

  export async function giveBox(server: ServerWrapper, player: PlayerWrapper, m: string, stacks: number, name?: string) {
    await server.execute(`pst givebox ${player.username} ${m} ${stacks}${name ? ' ' + name : ''}`);
    await sleep(200);
  }

  export async function give(server: ServerWrapper, player: PlayerWrapper, material: string, amount: number, m: string) {
    await server.execute(`pst give ${player.username} ${material} ${amount} ${m}`);
    await sleep(200);
  }

  /** Right-clicks the air with the held item and waits for the box's window. */
  export async function openBox(player: PlayerWrapper, offHand = false) {
    player.bot.activateItem(offHand);
    player.bot.deactivateItem();
    await waitUntil(() => player.bot.currentWindow?.type === 'minecraft:shulker_box', { timeout: 5000 });
    return player.bot.currentWindow!;
  }

  export const clientOf = (player: PlayerWrapper): any => (player.bot as any)._client;

  /** The total before an action must equal the total after it. */
  export async function conserved(server: ServerWrapper, m: string, action: () => Promise<void>): Promise<void> {
    const before = await count(server, m);
    await action();
    await sleep(500);
    expect(await count(server, m)).toBe(before);
  }
  ```
- [ ] Write the failing spec `harness.spec.ts`:
  - `the plugins load`: `plugins` lists PocketShulker, PocketShulkerTest, ViaVersion and
    ViaBackwards.
  - `a bot joins as a 26.1 client and stays connected`: `player.bot.version === '26.1'`; after a
    4 s sleep, `pst count x` still answers.
  - `the oracle counts items in an inventory, inside a box, and on the ground`: give 10 marked
    diamonds, expect `count = 10`. Give a box with 2 stacks, expect `138`. `clear` the player
    with `drop`... specifically, throw the diamonds with `bot.tossStack`, expect `138` while they
    lie on the ground. `kill @e[type=item]`, expect `128`.
- [ ] Run `TEST_TIMEOUT=90000 ./gradlew plugwrightTestLocal -PtestFiles=harness` and expect FAIL
  until the companion plugin and the build wiring are complete, then PASS (3 tests).
- [ ] Run `./gradlew build`. `build` must not start a server.
- [ ] Commit: "Live-server harness with a conservation oracle"

## Task 3: Session registry and the click decision (unit)

**Files:** create `<pkg>/Session.java`, `<pkg>/Sessions.java`; tests `SessionsTest.java`,
`MovesBoxTest.java`.
**Interfaces:**
```java
public record Session(@NotNull UUID id, @NotNull UUID player, @NotNull Inventory view) {}
public final class Sessions {
    public boolean start(@NotNull Session session);          // false if the player has one
    public @Nullable Session get(@NotNull UUID player);
    public @Nullable Session end(@NotNull UUID player);       // removes; null the second time
    public @NotNull List<Session> all();                      // a copy
}
// in PocketShulkerListener (Task 6), tested here first as a static method:
static boolean movesBox(@NotNull ClickType click, boolean currentIsBox, boolean cursorIsBox,
                        boolean hotbarIsBox, boolean offHandIsBox)
```

- [ ] Write the failing tests:
  ```java
  class SessionsTest {
      private final Inventory view = Mockito.mock(Inventory.class);

      @Test
      void aSecondSessionForTheSamePlayerIsRefused() {
          Sessions sessions = new Sessions();
          UUID player = UUID.randomUUID();
          Assertions.assertTrue(sessions.start(new Session(UUID.randomUUID(), player, this.view)));
          Assertions.assertFalse(sessions.start(new Session(UUID.randomUUID(), player, this.view)));
      }

      @Test
      void aSessionEndsOnlyOnce() {
          Sessions sessions = new Sessions();
          Session session = new Session(UUID.randomUUID(), UUID.randomUUID(), this.view);
          sessions.start(session);
          Assertions.assertEquals(session, sessions.end(session.player()));
          Assertions.assertNull(sessions.end(session.player()));
          Assertions.assertNull(sessions.get(session.player()));
      }

      @Test
      void allIsACopyOfWhatIsOpen() {
          Sessions sessions = new Sessions();
          Session session = new Session(UUID.randomUUID(), UUID.randomUUID(), this.view);
          sessions.start(session);
          List<Session> all = sessions.all();
          sessions.end(session.player());
          Assertions.assertEquals(List.of(session), all);
          Assertions.assertTrue(sessions.all().isEmpty());
      }
  }

  class MovesBoxTest {
      @ParameterizedTest
      @EnumSource(ClickType.class)
      void anyClickOnTheBoxItselfMovesIt(ClickType click) {
          Assertions.assertTrue(PocketShulkerListener.movesBox(click, true, false, false, false));
      }

      @ParameterizedTest
      @EnumSource(ClickType.class)
      void anyClickWithTheBoxOnTheCursorMovesIt(ClickType click) {
          Assertions.assertTrue(PocketShulkerListener.movesBox(click, false, true, false, false));
      }

      @Test
      void aNumberKeyMovesTheBoxOnlyWhenItSitsOnThatHotbarSlot() {
          Assertions.assertTrue(PocketShulkerListener.movesBox(ClickType.NUMBER_KEY, false, false, true, false));
          Assertions.assertFalse(PocketShulkerListener.movesBox(ClickType.LEFT, false, false, true, false));
      }

      @Test
      void anOffHandSwapMovesTheBoxOnlyWhenItIsInTheOffHand() {
          Assertions.assertTrue(PocketShulkerListener.movesBox(ClickType.SWAP_OFFHAND, false, false, false, true));
          Assertions.assertFalse(PocketShulkerListener.movesBox(ClickType.RIGHT, false, false, false, true));
      }

      @ParameterizedTest
      @EnumSource(ClickType.class)
      void aClickThatTouchesNoBoxIsAllowed(ClickType click) {
          Assertions.assertFalse(PocketShulkerListener.movesBox(click, false, false, false, false));
      }
  }
  ```
  `junit-jupiter-params` comes with the `junit-jupiter` aggregate.
- [ ] Run `./gradlew test` and expect FAIL: the types do not exist.
- [ ] Implement `Session` and `Sessions` (a `HashMap<UUID, Session>`; `start` uses
  `putIfAbsent`), and a `PocketShulkerListener` holding only
  `return currentIsBox || cursorIsBox || (click == ClickType.NUMBER_KEY && hotbarIsBox) || (click == ClickType.SWAP_OFFHAND && offHandIsBox);`.
- [ ] Run `./gradlew test` and expect PASS. Check that the count includes every `ClickType` case.
- [ ] Run `./gradlew build`.
- [ ] Commit: "Session registry and the click rule that keeps the open box still"

## Task 4: Open and close, the box empty in between

**Files:** create `<pkg>/BoxItems.java`, `<pkg>/Escrow.java`, `<pkg>/BoxSessions.java`; modify
`PocketShulkerPlugin.java`, `PocketShulkerListener.java`; spec `src/test/e2e/tests/basics.spec.ts`.
**Interfaces:**
```java
public final class BoxItems {
    public static final int SIZE = 27;
    public BoxItems(@NotNull NamespacedKey sessionKey);
    public static boolean isBox(@Nullable ItemStack item);
    public boolean isOpenable(@Nullable ItemStack item);
    public static @Nullable ItemStack @NotNull [] contents(@NotNull ItemStack box);
    public static boolean isEmpty(@NotNull ItemStack box);
    public static void setContents(@NotNull ItemStack box, @Nullable ItemStack @NotNull [] slots);
    public @Nullable UUID sessionTag(@Nullable ItemStack item);
    public void setSessionTag(@NotNull ItemStack box, @NotNull UUID session);
    public void clearSessionTag(@NotNull ItemStack box);
}
public final class Escrow {
    public record Entry(@NotNull UUID session, @Nullable ItemStack @NotNull [] contents) {}
    public Escrow(@NotNull NamespacedKey sessionKey, @NotNull NamespacedKey itemsKey);
    public void write(@NotNull Player player, @NotNull UUID session, @Nullable ItemStack @NotNull [] contents);
    public @Nullable Entry read(@NotNull Player player);
    public void clear(@NotNull Player player);
}
public final class BoxSessions {
    public BoxSessions(@NotNull Sessions sessions, @NotNull BoxItems items, @NotNull Escrow escrow,
                       @NotNull Function<Component, Inventory> views,
                       @NotNull Function<UUID, Player> players, @NotNull Logger logger);
    public boolean open(@NotNull Player player, @NotNull EquipmentSlot hand);
    public void syncAll();
    public void endOnClose(@NotNull Player player, @NotNull Inventory closed);
}
```

- [ ] Write the failing spec `basics.spec.ts`. Every test gives the bot a box with
  `giveBox(..., marker, stacks)` in hotbar slot 0 (inventory slot 36 in window terms; `pst box`
  takes the Bukkit slot index 0):
  - `opening shows the contents and leaves the box empty and tagged`: give a box with 3 stacks;
    `openBox`; the window's slots 0 to 2 hold 64 diamonds each; `box(slot 0)` is `tagged=true`
    with empty contents; `escrow` is true; `count` is 192.
  - `items taken out stay out and items put in stay in`: give a box with 2 stacks and 5 marked
    emeralds; open; take one stack out to an empty inventory slot (`clickWindow(0,0,0)`, then
    `clickWindow(<empty player slot>,0,0)`); put the emeralds in (pick them up, click slot 10);
    close with `bot.closeWindow`; `box(0)` is `tagged=false` with contents
    `[1:DIAMOND:64,10:EMERALD:5]`; `escrow` is false; conservation holds across the whole test;
    reopen and the window shows the same.
  - `the box opens from the off hand`: `pst givebox`, then move the box to the off hand with
    `/item replace entity <p> weapon.offhand from entity <p> hotbar.0`; `openBox(player, true)`;
    close; contents intact.
  - `the title is the box's custom name`: give a box named `Loot`; open; `window.title` contains
    `Loot`.
  - `a box opened and closed unchanged has the same components as before`: for a new box (`give
    <p> shulker_box`), a named box and a box with 27 stacks: read
    `data get entity <p> Inventory[{Slot:0b}]` before, open, close, read again. The two strings
    are equal.
  - `right-clicking a block places the box instead of opening it`: tp onto a stone floor, look at
    the floor, `bot.activateBlock`; no window opens; the block is a shulker box.
  - `a locked box, a box with a loot table, and a player without the permission are refused`:
    `give <p> shulker_box[lock={items:"minecraft:stick"}]`, then
    `give <p> shulker_box[container_loot={loot_table:"minecraft:chests/simple_dungeon"}]`; then a
    normal box after `pst perm <p> pocketshulker.use false`. In each case `activateItem`, wait
    1 s, and no window opens.
- [ ] Run `-PtestFiles=basics` and expect FAIL: nothing opens.
- [ ] Implement `BoxItems`:
  - `isBox`: `item != null && Tag.SHULKER_BOXES.isTagged(item.getType())`.
  - `isOpenable`: `isBox`, `amount == 1`, `!hasData(CONTAINER_LOOT)`, and not
    `getItemMeta() instanceof BlockStateMeta meta && meta.getBlockState() instanceof Lockable lock && lock.isLocked()`.
  - `contents`: a `SIZE` array from `getData(CONTAINER).contents()` by index, with empty items as
    `null`.
  - `isEmpty`: every slot of `contents` is `null`.
  - `setContents`: when every slot is `null`, `box.resetData(DataComponentTypes.CONTAINER)`, which
    puts back the item type's own default so a new box stays identical. Otherwise
    `box.setData(CONTAINER, ItemContainerContents.containerContents(list))`, where `list` holds the
    slots up to the last non-empty one, with `ItemStack.empty()` for each gap.
  - Tag methods: read through `item.getPersistentDataContainer()`; write through
    `editPersistentDataContainer`, `PersistentDataType.STRING`, `UUID.toString`.
- [ ] Implement `Escrow`: `write` sets both keys, using
  `ItemStack.serializeItemsAsBytes(<array with ItemStack.empty() for null>)`; `read` returns
  `null` when either key is missing, and turns empties back into `null`; `clear` removes both keys.
- [ ] Implement `BoxSessions.open` in the spec's order: refuse when a session or an escrow
  exists, or the hand item is not openable; read the contents; make the id; `setContents(box,
  empty)` and `setSessionTag`; put it back with `inventory.setItem(hand, box)`; `escrow.write`;
  `views.apply(title)` with `setContents`; `sessions.start`; `player.openInventory(view)`. If the
  returned view is `null` or its top inventory is not `view`, call `endOnClose(player, view)` and
  return false. The title is `CUSTOM_NAME`, else `Component.translatable("container.shulkerBox")`.
- [ ] Implement `syncAll`: for each session whose player is online, `escrow.write(player, id,
  view.getContents())`.
- [ ] Implement `endOnClose`: return unless `sessions.get(player)` has `view == closed`. Otherwise
  `sessions.end`, then `restoreToInventory(player, session.id(), session.view().getContents())`:
  - go through every `PlayerInventory` index `0..getSize()-1`, then the cursor. For each item
    tagged with the session id, clear the tag; into the first whose `isEmpty`, `setContents`.
    Write each item back with `setItem` or `setItemOnCursor`;
  - if none took the contents, log a `WARNING` with the player name and session id, `addItem`
    the non-null contents, and `world.dropItem(player.getLocation(), leftover)` for each
    leftover;
  - finally `escrow.clear(player)`.
- [ ] Listener: `onInteract` (not `ignoreCancelled`): if the player has a session, cancel and
  return. Then require `RIGHT_CLICK_AIR`, `useItemInHand() != DENY`, a hand, and
  `pocketshulker.use`. If `open` succeeds, cancel. `onClose`: `endOnClose`.
- [ ] Plugin wiring as in the spec: keys `session`, `escrow_session`, `escrow_items`; views
  `title -> Bukkit.createInventory(null, InventoryType.SHULKER_BOX, title)`; players
  `Bukkit::getPlayer`; `runTaskTimer(this, boxSessions::syncAll, 1L, 1L)`.
- [ ] Run `-PtestFiles=basics` and expect PASS. If the components test fails on `container`,
  check the item type's default with `data get` on a new box and fix `setContents`. Do not
  loosen the test.
- [ ] Run `./gradlew build`.
- [ ] Commit: "Open a shulker box from the hand, emptied while open and escrowed in player data"

## Task 5: Every way a session ends

**Files:** modify `BoxSessions.java`, `PocketShulkerListener.java`, `PocketShulkerPlugin.java`;
spec `src/test/e2e/tests/endings.spec.ts`.
**Interfaces:**
```java
public void endOnDeath(@NotNull PlayerDeathEvent event);
public void endIfOpen(@NotNull Player player);   // quit fallback, disable
public void recover(@NotNull Player player);     // join
public void endAll();                            // disable
```

- [ ] Write the failing spec `endings.spec.ts`. Every test: a box with 3 marked stacks in slot
  0; open it; take one stack out into the player's inventory; then the ending. Conservation
  holds around the whole test. Afterwards, check where the contents went:
  - `closing restores`: `bot.closeWindow`; `box(0)` holds 2 stacks, untagged; no escrow.
  - `quitting restores, and the box is saved restored`: `bot.quit()`; rejoin with
    `createPlayer({ username })`; `box(0)` holds 2 stacks, untagged; no escrow.
  - `quitting in the same tick as a click`: `clickWindow` without awaiting, then
    `clientOf(player).end()` right after; rejoin; conservation, and the box is untagged.
  - `being kicked restores`: `kick <name>`; rejoin; as for quitting.
  - `dying drops the box with its contents`: `gamerule keep_inventory false`; `kill <name>`;
    the dropped box (an `Item` entity) holds the 2 stacks. Check with
    `data get entity @e[type=item,limit=1,nbt={Item:{id:"minecraft:shulker_box"}}] Item`. The
    contents are not also loose on the ground, which conservation proves. Respawn the bot.
  - `dying under keepInventory keeps the box with its contents`: `gamerule keep_inventory
    true`; kill; respawn; `box(0)` holds 2 stacks, untagged. Reset the gamerule after.
  - `another inventory opened over the box restores it`: `pst openchest <name>`; the box is
    restored; the chest window is open.
  - `teleporting to another world while open`: `execute in minecraft:the_nether run tp <name> 0
    100 0`; the box is restored or still open. Either way, after `closeWindow` conservation
    holds and the box is untagged.
  - `changing gamemode while open`: `gamemode adventure <name>`, then `gamemode survival
    <name>`; close; restored.
  - `disabling the plugin with a box open restores it`: a server stop cannot be driven from
    inside a plugwright run, so the stop path is exercised through what it calls, `onDisable`:
    `pst disable`; the window closes and the box is restored and untagged; then `pst enable`,
    and a fresh open works.
- [ ] Run `-PtestFiles=endings` and expect FAIL: death and keepInventory lose or misplace the
  contents, the disable case leaves the box tagged, and the quit fallback is missing.
- [ ] Implement `endOnDeath`, at `EventPriority.MONITOR` with `ignoreCancelled = true`, so a
  plugin that cancels the death keeps the session alive:
  - `sessions.end`, return if null;
  - contents = `view.getContents()`;
  - look in `getDrops()`, and in `getItemsToKeep()` when `getKeepInventory()`. Clear the tag on
    every tagged item found, and write the contents into the first empty one;
  - when `getKeepInventory()`, also run the inventory restore, so the box in the live inventory
    is untagged and gets the contents if it is the one that survives. The live test decides
    which object survives. If the test shows both survive with contents, take out whichever
    write it proves redundant. Never keep two writes that the test does not show are exclusive;
  - if nothing took the contents, add them to `getItemsToKeep()` under keepInventory, otherwise
    to `getDrops()`, and log the fallback;
  - `escrow.clear`.
- [ ] `endIfOpen`: if a session exists, run the `endOnClose` restore with the session's own view.
  Listener `onQuit` calls it at `MONITOR`.
- [ ] `recover`: when `escrow.read` is non-null, log a `WARNING` and restore into the inventory
  with the entry's id and contents. Listener `onJoin` calls it. The plugin calls it for every
  online player in `onEnable`.
- [ ] `endAll`: `closeInventory()` for each session's online player, then `endIfOpen` for any
  left. `onDisable` calls it.
- [ ] Run `-PtestFiles=endings` and expect PASS. Then run the whole suite.
- [ ] Run `./gradlew build`.
- [ ] Commit: "Every way a session ends puts the contents back exactly once"

## Task 6: Locks and the click and packet catalogue

**Files:** modify `PocketShulkerListener.java`; specs `clicks.spec.ts`, `packets.spec.ts`.

- [ ] Write the failing specs. Each test has the box in hotbar slot 0 with 3 marked stacks,
  plus 16 marked emeralds in a player slot; open; then the action. Each is wrapped in
  `conserved`, then closed, and the box is checked: untagged, and the contents are what the
  allowed moves left. Window slot numbers: 0 to 26 are the box, 27 to 53 the player's main
  inventory, 54 to 62 the hotbar. The box is at window slot 54.

  `clicks.spec.ts`, using `bot.clickWindow(slot, button, mode)`:
  - mode 0 (pickup), left and right, on the box: refused, and the cursor stays empty.
  - mode 0, an item on the cursor placed onto the box slot: refused.
  - mode 1 (shift), on the box: refused. On a box item: moves it to the player inventory.
  - mode 2 (swap) with buttons 0 to 8: from a box slot to the hotbar slot holding the box,
    refused; from the box's own slot to another hotbar slot, refused; others allowed.
  - mode 2 with button 40 (off-hand swap) on the box: refused. With the box in the off hand,
    button 40 on any slot: refused.
  - mode 3 (clone) on the box in survival: nothing happens.
  - mode 4 (throw), Q and Ctrl+Q, on the box: refused. On a box item: dropped, and still counted
    on the ground.
  - mode 4 at slot -999 with an empty cursor, and with the emeralds on the cursor: the
    emeralds are thrown and counted on the ground.
  - mode 5 (drag), left and right, across three box slots with emeralds; and a drag that
    includes the box's slot: the box never moves.
  - mode 6 (double-click collect) with diamonds on the cursor: collects from the box and the
    inventory without duplicating.
  - nesting: a second box on the cursor placed into a box slot, by click and by shift: refused,
    as vanilla does.

  `packets.spec.ts`, raw `clientOf(player).write(...)` while the box is open:
  - `block_dig` status 3 and 4 (drop the stack, drop one) with the box held: refused; the box
    is still in slot 0.
  - `block_dig` status 6 (swap hands): refused.
  - `held_item_slot` to 4, then `use_item`: no second open, and the held slot stays 0.
  - `use_item` again for the same hand: no second session (`escrow` still names one session,
    and the window is unchanged).
  - `block_place` (use item on a block) at a block next to the player: no block is placed.
  - `use_entity` on an item frame and on an armour stand next to the player: the frame and the
    stand stay empty.
  - `window_click` with a stale window id: ignored. With a stale state id: resynced, and nothing
    moves.
  - `close_window`, then `window_click` against the old window id: ignored.

  Cheat-client cases, in the same file. A modified client can send any of these:
  - a burst of 100 `window_click` packets in one write loop, with no awaiting, alternating a box
    stack between a box slot and an inventory slot;
  - 20 `use_item` packets in one write loop, with the box in hand and no window open: exactly
    one session opens;
  - a `window_click` whose carried item and changed-slot list claim 64 diamonds that do not
    exist: the server ignores the claim and resyncs;
  - `window_click` at slots 63, 1000 and -2: no effect, and the bot stays connected or is
    kicked without anything moving;
  - `close_window` for a window id that was never opened, while the box is open: the session
    stays consistent. After a real close, the box is restored once.
  Research-derived cases, added 2026-12-02 from a sourced survey of other plugins' dupe fixes,
  hacked-client modules and the Paper and Mojang trackers. The IDs refer to the spec's
  research table:
  - A2: three identical boxes with identical contents in hotbar 0, hotbar 1 and the off hand.
    Open hotbar 0, add an item, close. Only hotbar 0 changes; the other two hash as before.
  - A4: a box in each hand, one right-click. Exactly one session opens, and the off-hand box
    hashes as before.
  - A8: an item picked onto the window-0 cursor, then a raw `use_item` with the box in hand.
    Close. The cursor item exists exactly once.
  - A10: raw `use_item_on` at a decorated pot, a shelf and a crafter while open. The box stays
    in slot 0.
  - B1: no close packet ever. Walk, pick up items, take damage, `save-all`, change world, then
    a click on the old window id, then quit. Conservation holds, and the box is restored on
    rejoin.
  - B2: in one write loop, `use_item` then a malformed packet that gets the bot kicked; and
    throw clicks then a socket close. Conservation holds, and no escrow is left after rejoin and
    a second quit.
  - B3: a second connection with the same name while the box is open.
  - B4: `place_recipe` spam until the server kicks the bot (Paper's own spam kick, from the
    network thread). Rejoin, conservation holds, and the box is untagged.
  - B5: in one write loop, clicks, close, `use_item` (reopen), clicks, a throw, then a socket
    close.
  - D1: `pick_item_from_block` at a placed shulker box and `pick_item_from_entity` while open.
    The open box stays in its slot. **New lock:** cancel `PlayerPickItemEvent` while a session
    is open, which none of the existing locks covers.
  - D2: `place_recipe` for window 0 and for the box's window while open. Nothing moves.
  - D3: a survival bot sends `set_creative_mode_slot` over the box's slot. It is ignored.
  - D5: `use_entity` with both `interact` and `interact_at` at an armour stand.
- [ ] Run both and expect FAIL wherever no lock exists yet.
- [ ] Implement the locks, as in the spec: `onClick` uses `movesBox` with
  `items.sessionTag(x) != null` for the current item, the cursor, the hotbar item (when
  `getHotbarButton() >= 0`) and the off hand. `onDrag` checks `getOldCursor()`. `onDrop` checks
  the dropped stack. `onSwapHands`, `onHeldItem` and `onInteractEntity` cancel whenever a
  session exists. All are `ignoreCancelled = true`.
- [ ] Run both and expect PASS, then the whole suite.
- [ ] Run `./gradlew build`.
- [ ] Commit: "Lock the open box in place against every click and packet"

## Task 7: Edges

**Files:** spec `edges.spec.ts`. Code changes only where a test finds a bug.

- [ ] Write the spec:
  - `a full inventory on the fallback restore drops the rest at the player's feet`: fill the
    inventory with marked stone; open a box with 3 stacks; `item replace entity <p> hotbar.0
    with air`, which destroys the tagged box (one shulker, not counted: it is unmarked);
    `closeWindow`. The 3 stacks are on the ground. Count before = count after + 0, since the box
    itself is not marked.
  - `/clear while open`: open; `clear <p>`; close; the contents come back to the player. Count
    the stacks inside the box before the clear against the inventory after.
  - `bundles`: a marked bundle with 10 emeralds inside the box; take the bundle out, put
    emeralds in it with a right click, put it back; conservation.
  - `two players at once`: both open their own boxes and swap items through drops in between;
    conservation per marker.
  - `fifty open, move, close cycles`: alternating one stack in and one out; conservation, and
    the last state matches the moves.
  Research-derived cases:
  - A6: the bot sends a "take box slot 0" click every tick while the console kills it, with and
    without `keepInventory`. Conservation holds.
  - A11: A opens a box; `/item replace` moves A's tagged, empty box to B; B opens it; A closes,
    then B closes. A's contents end up with A, and B's box is untagged.
  - C1: since 1.21.10 a teleport no longer closes the window. Open the box, then: stand in a
    nether portal (set with `setblock`); stand in an end portal; land an ender pearl thrown
    before opening; and `/tp` to another world. After each, close and check.
  - C2: ride a chested donkey and send `player_command` open-inventory while the box is open.
    Move items in the donkey's window. Conservation holds.
  - C5: the companion cancels `InventoryOpenEvent` for the box's view (`pst cancelopen`). The
    right-click restores the box at once, and there is no stack overflow in the log.
  - C7: the companion cancels `PlayerDeathEvent` at `HIGHEST` (`pst canceldeath`), then the
    console kills the bot. The session stays open and conservation holds. Separately, the
    companion empties the drops at `HIGHEST` (`pst cleardrops`). The contents are dropped
    by the fallback, not lost.
  - C8: a box of 27 writable books at maximum size. Open, `save-all flush`. The log has no
    "Failed to save player data".
  - C10: rerun A6, B2 and the same-tick quit with `/tick rate 2`.
  - D8: a totem in the off hand, `/damage` to lethal while open, close. Conservation holds.
- [ ] Run, fix what fails test-first (write the narrow failing case, fix, rerun), and run the
  whole suite.
- [ ] Run `./gradlew build`.
- [ ] Commit: "Edge cases: full inventories, destroyed boxes, bundles, two players, cycles"

## Task 8: Crash recovery

**Files:** spec `crash.spec.ts`; possibly `build.gradle.kts`.

- [ ] Find out whether plugwright 3.0.0 can restart its server within a run: read
  `runner-package/lib/environments/local.ts` for a restart or reconnect path.
- [ ] If it can:
  - write the spec: open a box with 3 stacks; take 1 out; `sleep(200)`; `save-all flush`;
    `pst halt`; restart; rejoin under the same name;
  - expect the box to hold the 2 stacks, untagged; the inventory to hold the 1 stack; no
    escrow; and the count to equal the count at the save;
  - a second case: take an item out *after* the save, then halt. After restart the state
    equals the save: the box and the inventory agree with each other, nothing is duplicated.
- [ ] C4: a real `/stop` with the box open, using the same restart path. Spigot reports that
  `closeInventory()` in `onDisable` fires no close event (SPIGOT-8052), so this exercises
  `endAll`'s direct restore.
- [ ] If it cannot, write a Gradle task `crashTest` that drives the same steps: start the
  server, run a one-spec plugwright pass up to the halt, start the server again, and run a
  second pass that checks. If that is not workable either, write the case into Known
  limitations in the spec, and say so. Do not fake it.
- [ ] Commit: "Crash recovery puts the escrowed contents back on join"

## Task 9: CI, docs, finish

**Files:** create `.github/workflows/build.yml`, `.github/workflows/live-tests.yml`; modify
`README.md`, `CLAUDE.md`.

- [ ] `build.yml`: Families' shape, with JDK 25 and `./gradlew build`, uploading the jar from
  `main` only.
- [ ] `live-tests.yml`: Families' shape, `workflow_dispatch` only, with JDK 25, Node 22,
  `TEST_TIMEOUT=180000 ./gradlew plugwrightTestLocal`, and the server log uploaded always.
- [ ] `CLAUDE.md`: the commands (`build`, `test`, `runServer`, `plugwrightTestLocal`,
  `-PtestFiles`), the design in three lines with a link to the spec, and the 26.1 bot plus
  ViaBackwards arrangement and why.
- [ ] Run `./gradlew build` and the whole live suite one last time. Record both counts.
- [ ] Commit: "CI and documentation"
