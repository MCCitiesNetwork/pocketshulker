# PocketShulker

A Paper 26.3 plugin (Java 25) that opens shulker boxes from the hand without duplicating items.
Built to the paper-plugin-playbook conventions. Licence GPL-3.0.

## Commands

```bash
./gradlew build                     # compile, Checkstyle, unit tests, jar
./gradlew test                      # unit tests only; check the result count, not just the exit status
./gradlew runServer                 # a Paper 26.3 dev server with the plugin installed

TEST_TIMEOUT=900000 ./gradlew plugwrightTestLocal                    # every live-server spec (~15 min)
TEST_TIMEOUT=90000 ./gradlew plugwrightTestLocal -PtestFiles=basics  # one spec file
./gradlew crashTest                 # crash and stop with a box open, then restart; run the live tests once first
```

Live tests and crash tests are never part of `build`. They need Node.js.

## Design, in three lines

While a box is open, the item is empty and tagged with a session id, and its contents exist only
in the open window, so no path out of the hand can duplicate them. A copy is escrowed per slot
in the player's own data, which is saved together with their inventory, so a crash rolls both
back to the same moment. Every session ends exactly once and puts the contents back into the
tagged box, or into the inventory if the box is gone; deaths are handled in the death event.

Read `docs/superpowers/specs/2026-12-02-pocketshulker-design.md` before changing behaviour. It
records why each choice was made, the research behind the tests, and the measured costs.

## Layout

One Gradle project. `buildSrc` holds `pocketshulker-conventions` (toolchain, compiler flags,
JUnit, Checkstyle). Every version is in `gradle/libs.versions.toml`; the project version is in
`gradle.properties`. Nothing is bundled, so there is no Shadow.

- `src/main/java/.../pocketshulker/`: the plugin (`BoxSessions` holds the rules).
- `src/test/java/`: unit tests. `ItemStack` needs a server, so `BoxSessionsTest` mocks `BoxItems`
  (its methods are instance methods for that reason) and `EscrowTest` passes `Escrow` a failing
  deserialiser. Keep those seams: they are the only tests of what a failure mid-open or
  mid-restore leaves behind. Scheduling is a hook too (`BoxSessions`' resend, the listener's
  stale-window close): the plugin skips them while disabling, when the scheduler refuses tasks.
- `src/e2ePlugin/`: a test-only companion plugin (`pst` commands: the conservation count, box
  and escrow inspection, misbehaving-plugin switches, `halt`). Staged onto the test server only.
- `src/test/e2e/tests/`: the plugwright specs; `support/boxes.ts` holds the shared helpers.
- `src/test/e2e/crash/crash-test.mjs`: the crash and stop cases, run by `crashTest`.

## Live tests: things that are not obvious

- Bots speak 26.1 (the newest protocol mineflayer knows); ViaVersion and ViaBackwards on the test
  server translate. `plugins/bots-26-1.ts` forces the version and sends `tick_end` after each
  movement packet, which 26.3 requires. Taken from Families.
- `build.gradle.kts` replaces plugwright's server jar with the Paper build pinned (and sha256-
  checked) in the catalog, and forces the whitelist off and `max-players=200` before each start.
- Every test stands its player on a stone platform at y=200 looking at open sky: a right-click
  only counts as on the air when nothing is in reach.
- Every dupe test counts its own marked items everywhere on the server before and after
  (`pst count`), and checks `pst warnings`: none after an ordinary ending, the expected one after
  a fallback. `giveBox` forgets earlier warnings, so every test starts clean. A test that kills summoned entities must also clear the ground
  (`removeTestEntities`), or the next player picks the drops up.
- With a container window open, the bot keeps the player's own slots in that window, not in
  `bot.inventory`, until it closes: `clientSlot` reads the right one. A real client predicts a
  drop or a block placement and the bot does not, so client-view tests apply the prediction
  themselves (`clientview.spec.ts`).
- The bot's `clickWindow` rejects the off-hand key (mode 2, button 40) without sending it, and
  test click helpers swallow errors: send such clicks as raw `window_click` packets.
- `scale.spec.ts` runs last on purpose: 150 bots leaving keep the server busy for seconds.
