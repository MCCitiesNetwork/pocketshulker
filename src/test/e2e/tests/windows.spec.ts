import { test, expect, sleep, type PlayerWrapper, type ServerWrapper } from '@plugwright/runner';
import { FULL, box, count, escrow, expectNoWarnings, warnings, give, giveBox, marker, openBox, ready } from './support/boxes.js';

/*
 * The plugin-made window, from the second research pass: bugs GUI and menu frameworks have fixed
 * in plugin-created inventories (Hibernia, InventoryFramework, InvUI, AnvilGUI, triumph-gui and
 * others), and the paths through Paper's own container code they pointed at.
 */

type CreatePlayer = (options?: { username?: string }) => Promise<PlayerWrapper>;

async function click(player: PlayerWrapper, slot: number, button = 0, mode = 0): Promise<void> {
    await player.bot.clickWindow(slot, button, mode).catch(() => undefined);
    await sleep(100);
}

function closeAny(player: PlayerWrapper): void {
    if (player.bot.currentWindow) {
        player.bot.closeWindow(player.bot.currentWindow);
    }
}

async function rejoin(server: ServerWrapper, player: PlayerWrapper, createPlayer: CreatePlayer): Promise<PlayerWrapper> {
    const name = player.username;
    player.bot.quit();
    const deadline = Date.now() + 10000;
    while ((await server.execute('list')).includes(name) && Date.now() < deadline) {
        await sleep(200);
    }
    const again = await createPlayer({ username: name });
    await ready(server, again);
    return again;
}

for (const [when, hook] of [['before', 'closeondrag'], ['after', 'closeondraglate']] as const) {
    test(`another plugin closing the window in a drag, ${when} PocketShulker sees it, loses nothing`, async ({ player, server }) => {
        const m = marker();
        await giveBox(server, player, m, 3);
        await give(server, player, 'emerald', 16, m);
        await openBox(player);

        // The emeralds (hotbar 1, window 55) onto the cursor, then dragged over box slots 5 to 7.
        await click(player, 55, 0, 0);
        await server.execute(`pst misbehave ${hook} true`);
        try {
            await click(player, -999, 0, 5);
            for (const slot of [5, 6, 7]) {
                await click(player, slot, 1, 5);
            }
            await click(player, -999, 2, 5);
            await sleep(500);
        } finally {
            await server.execute(`pst misbehave ${hook} false`);
        }
        closeAny(player);
        await sleep(1000);

        expect(await count(server, m)).toBe(192 + 16);
        expect(await escrow(server, player)).toBe(false);
        expect((await box(server, player, 0))?.tagged).toBe(false);
        await server.execute('kill @e[type=item]');
    });
}

for (const [kind, value] of [['a malformed string', '"x"'], ['a number', '1']] as const) {
    test(`another box whose session tag is ${kind} cannot make a closed box come back twice`, async ({ player, server, createPlayer }) => {
        const m = marker();
        // Possible only through commands, creative or another plugin; it must still not dupe. In
        // hotbar 0, before the real box in hotbar 1, so the restore reads its tag first: after
        // the real box is filled, a throw could no longer leave the escrow behind.
        await ready(server, player);
        await server.execute(`give ${player.username} shulker_box[custom_data={PublicBukkitValues:{"pocketshulker:session":${value}}}]`);
        await giveBox(server, player, m, 3);
        player.bot.setQuickBarSlot(1);
        await sleep(250);

        const window = await openBox(player);
        player.bot.closeWindow(window);
        await sleep(500);
        const again = await rejoin(server, player, createPlayer);

        expect(await count(server, m)).toBe(192);
        expect(await escrow(server, again)).toBe(false);
        expect(await box(server, again, 1)).toEqual({ tagged: false, contents: FULL });
    });
}

test('another box with a malformed session tag in the death drops cannot make the contents come back twice', async ({ player, server, createPlayer }) => {
    const m = marker();
    await server.execute('gamerule keep_inventory false');
    // Before the real box, so it comes first in the drops.
    await ready(server, player);
    await server.execute(`give ${player.username} shulker_box[custom_data={PublicBukkitValues:{"pocketshulker:session":"x"}}]`);
    await giveBox(server, player, m, 3);
    player.bot.setQuickBarSlot(1);
    await sleep(250);
    await openBox(player);

    await server.execute(`kill ${player.username}`);
    await sleep(1000);
    const again = await rejoin(server, player, createPlayer);

    expect(await count(server, m)).toBe(192);
    expect(await escrow(server, again)).toBe(false);
    // A throw here leaves the escrow for the join to hand back: the count holds, and only the
    // recovery's warning shows the restore did not finish.
    await expectNoWarnings(server);
    await server.execute('kill @e[type=item]');
});

test('a creative client writing its own slots while the box is open cannot copy or remove the box', async ({ player, server, createPlayer }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    await server.execute(`gamemode creative ${player.username}`);
    await sleep(250);
    await openBox(player);
    await sleep(250);
    // The tagged, empty box as the client sees it in hotbar 0 (window 36 of the player's own window).
    const tagged = player.bot.inventory.slots[36];
    expect(tagged?.name).toBe('shulker_box');

    // (a) A copy of the tagged box into hotbar 3; (b) the box's own slot emptied. Both are refused
    // before PocketShulker's click lock is reached: with the lock disabled for creative events,
    // this test still passes. It guards that the refusal stays, and that nothing is lost after.
    await player.bot.creative.setInventorySlot(39, tagged).catch(() => undefined);
    await player.bot.creative.setInventorySlot(36, null).catch(() => undefined);
    await sleep(500);

    expect(await box(server, player, 0)).toEqual({ tagged: true, contents: [] });
    expect(await box(server, player, 3)).toBeNull();
    expect(await count(server, m)).toBe(192);

    // After a refused creative write, the server did not act on this bot's close packet (seen
    // through ViaBackwards; cause not established, see the spec). Quitting ends the session.
    await server.execute(`gamemode survival ${player.username}`);
    const again = await rejoin(server, player, createPlayer);
    expect(await count(server, m)).toBe(192);
    expect(await box(server, again, 0)).toEqual({ tagged: false, contents: FULL });
    expect(await escrow(server, again)).toBe(false);
});

test('an admin taking the open box out of the player\'s inventory gets an empty box; the contents stay with the player', async ({ player, server, createPlayer }) => {
    const admin = await createPlayer();
    const m = marker();
    await giveBox(server, player, m, 3);
    await ready(server, admin);
    await openBox(player);

    expect(await server.execute(`pst invsee ${admin.username} ${player.username}`)).toContain('opened');
    await sleep(500);
    const view = admin.bot.currentWindow;
    expect(view).toBeTruthy();
    // The player's hotbar 0 is the first slot of the admin's view; take it into the admin's own hotbar 0.
    await click(admin, 0, 0, 0);
    await click(admin, view!.inventoryStart + 27, 0, 0);
    closeAny(admin);
    closeAny(player);
    await sleep(500);

    expect(await count(server, m)).toBe(192);
    expect(await escrow(server, player)).toBe(false);
    // The admin's box was empty while the player had it open; it opens, empty, as their own.
    const taken = await box(server, admin, 0);
    expect(taken?.contents).toEqual([]);
    const window = await openBox(admin);
    expect(window.slots.slice(0, 27).every((slot: any) => slot === null)).toBe(true);
    closeAny(admin);
    await sleep(500);
    expect(await box(server, admin, 0)).toEqual({ tagged: false, contents: [] });
    expect(await warnings(server)).toContain('No box tagged');
});
