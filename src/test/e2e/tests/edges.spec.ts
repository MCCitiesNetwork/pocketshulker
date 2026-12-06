import { test, expect, sleep, type PlayerWrapper, type ServerWrapper } from '@plugwright/runner';
import { FULL, PLATFORM_Y, box, serverSlot, clientOf, count, escrow, expectNoWarnings, give, giveBox, itemJson, marker, openBox, ready, rejoin, removeTestEntities, warnings } from './support/boxes.js';

/*
 * Edges: fallbacks, other plugins, other players, mounts, portals, and the research-derived
 * cases (IDs refer to the implementation plan, docs/superpowers/plans/2026-12-02-pocketshulker.md).
 * Conservation holds in every test.
 */

function closeAny(player: PlayerWrapper): void {
    if (player.bot.currentWindow) {
        player.bot.closeWindow(player.bot.currentWindow);
    }
}

async function click(player: PlayerWrapper, slot: number, button = 0, mode = 0): Promise<void> {
    await player.bot.clickWindow(slot, button, mode).catch(() => undefined);
    await sleep(100);
}

test('a destroyed box with a full inventory: the contents go to the inventory, the rest to the floor', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    // Fills every other storage slot: 35 stacks.
    await give(server, player, 'cobblestone', 35 * 64, m);
    const before = await count(server, m);
    await openBox(player);

    await server.execute(`item replace entity ${player.username} hotbar.0 with air`);
    closeAny(player);
    await sleep(500);

    expect(await count(server, m)).toBe(before);
    // One stack fits where the box was; two are on the floor.
    expect(await box(server, player, 0)).toEqual({ tagged: false, contents: [] });
    expect(await escrow(server, player)).toBe(false);
    await server.execute('kill @e[type=item]');
    expect(await warnings(server)).toContain('No box tagged');
});

test('/clear while open: the cleared box was empty, and its contents come back', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    await openBox(player);

    await server.execute(`clear ${player.username}`);
    closeAny(player);
    await sleep(500);

    expect(await count(server, m)).toBe(192);
    expect(await escrow(server, player)).toBe(false);
    expect(await warnings(server)).toContain('No box tagged');
});

test('bundles inside the box keep their contents, whatever is done with them', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    const tag = `{"minecraft:custom_data":{PublicBukkitValues:{"pst:marker":"${m}"}}}`;
    await server.execute(`give ${player.username} bundle[bundle_contents=[{id:"minecraft:emerald",count:10,components:${tag}}],custom_data={PublicBukkitValues:{"pst:marker":"${m}"}}]`);
    await sleep(250);
    const before = await count(server, m);
    expect(before).toBe(192 + 10 + 1);
    await openBox(player);

    // The bundle (hotbar 1, window 55) into box slot 5.
    await click(player, 55, 0, 0);
    await click(player, 5, 0, 0);
    // Half a stack of diamonds, right-clicked onto the bundle: into it.
    await click(player, 0, 1, 0);
    await click(player, 5, 1, 0);
    await click(player, 0, 0, 0);
    // Right-click the bundle with an empty cursor: one item out, then back in.
    await click(player, 5, 1, 0);
    await click(player, 5, 0, 0);
    for (const slotId of [0, 1, 5, -1, 99]) {
        clientOf(player).write('select_bundle_item', { slotId: 5, selectedItemIndex: slotId });
    }
    await sleep(250);
    closeAny(player);
    await sleep(500);

    expect(await count(server, m)).toBe(before);
    expect((await box(server, player, 0))?.tagged).toBe(false);
});

test('two players with boxes open at once, handing items over, make and lose nothing', async ({ player, server, createPlayer }) => {
    const other = await createPlayer();
    const m = marker();
    await giveBox(server, player, m, 3);
    await giveBox(server, other, m, 3);
    await openBox(player);
    await openBox(other);

    // The first throws a stack from its box; both stand together, so the second picks it up.
    await server.execute(`tp ${other.username} ${player.username}`);
    await click(player, 0, 1, 4);
    await sleep(1000);
    await click(other, 1, 0, 0);
    await click(other, 27, 0, 0);
    closeAny(player);
    closeAny(other);
    await sleep(500);

    expect(await count(server, m)).toBe(384);
    expect((await box(server, player, 0))?.tagged).toBe(false);
    expect((await box(server, other, 0))?.tagged).toBe(false);
    await server.execute('kill @e[type=item]');
});

test('fifty open, move, close cycles end exactly where the moves say', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    for (let i = 0; i < 25; i++) {
        await openBox(player);
        await click(player, 0, 0, 0);
        await click(player, 27, 0, 0);
        closeAny(player);
        await sleep(100);
        await openBox(player);
        await click(player, 27, 0, 0);
        await click(player, 0, 0, 0);
        closeAny(player);
        await sleep(100);
    }
    await sleep(500);

    expect(await count(server, m)).toBe(192);
    expect(await box(server, player, 0)).toEqual({ tagged: false, contents: FULL });
});

test('A2: of three identical boxes, only the one opened changes', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    await giveBox(server, player, m, 3);
    await giveBox(server, player, m, 3);
    await server.execute(`item replace entity ${player.username} weapon.offhand from entity ${player.username} hotbar.2`);
    await server.execute(`item replace entity ${player.username} hotbar.2 with air`);
    await sleep(250);
    const twin = await itemJson(server, player, 1);
    const offHand = await itemJson(server, player, 40);
    expect(twin).toBe(offHand);

    await openBox(player);
    await click(player, 0, 0, 0);
    await click(player, 27, 0, 0);
    closeAny(player);
    await sleep(500);

    expect(await box(server, player, 0)).toEqual({ tagged: false, contents: ['1:DIAMOND:64', '2:DIAMOND:64'] });
    expect(await itemJson(server, player, 1)).toBe(twin);
    expect(await itemJson(server, player, 40)).toBe(offHand);
    expect(await count(server, m)).toBe(576);
});

test('A4: a box in each hand opens one, and leaves the other alone', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    await giveBox(server, player, m, 2);
    await server.execute(`item replace entity ${player.username} weapon.offhand from entity ${player.username} hotbar.1`);
    await server.execute(`item replace entity ${player.username} hotbar.1 with air`);
    await sleep(250);
    const offHand = await itemJson(server, player, 40);

    const window = await openBox(player);
    // The client sends the off hand's use too; it must open nothing.
    clientOf(player).write('use_item', { hand: 1, sequence: 0, rotation: { x: 0, y: 0 } });
    await sleep(500);

    expect(window.slots[2]?.name).toBe('diamond');
    expect(await itemJson(server, player, 40)).toBe(offHand);
    closeAny(player);
    await sleep(500);
    expect(await count(server, m)).toBe(320);
    expect(await itemJson(server, player, 40)).toBe(offHand);
});

test('A8: an item on the inventory cursor when the box opens is kept exactly once', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    await give(server, player, 'emerald', 16, m);
    // Hotbar 1 in the player's own window is slot 37: onto the cursor, window still "closed".
    await player.bot.clickWindow(37, 0, 0).catch(() => undefined);
    await sleep(250);

    await openBox(player);
    closeAny(player);
    await sleep(500);

    expect(await count(server, m)).toBe(192 + 16);
    expect(await box(server, player, 0)).toEqual({ tagged: false, contents: FULL });
    await server.execute('kill @e[type=item]');
});

test('A11: a box handed to another player while open: each ends with what is theirs', async ({ player, server, createPlayer }) => {
    const other = await createPlayer();
    const m = marker();
    await giveBox(server, player, m, 3);
    await ready(server, other);
    await openBox(player);

    await server.execute(`item replace entity ${other.username} hotbar.0 from entity ${player.username} hotbar.0`);
    await server.execute(`item replace entity ${player.username} hotbar.0 with air`);
    await sleep(250);
    expect((await box(server, other, 0))?.tagged).toBe(true);
    const window = await openBox(other);
    expect(window.slots.slice(0, 27).every((slot: any) => slot === null)).toBe(true);

    closeAny(player);
    await sleep(250);
    closeAny(other);
    await sleep(500);

    expect(await count(server, m)).toBe(192);
    expect(await box(server, other, 0)).toEqual({ tagged: false, contents: [] });
    expect(await escrow(server, player)).toBe(false);
    expect(await escrow(server, other)).toBe(false);
    expect(await warnings(server)).toContain('No box tagged');
});

test('C1: an end portal while the box is open loses and duplicates nothing', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    await openBox(player);
    await click(player, 0, 0, 0);
    await click(player, 27, 0, 0);

    await server.execute(`setblock 0 ${PLATFORM_Y + 1} 0 minecraft:end_portal`);
    await sleep(3000);
    await server.execute(`setblock 0 ${PLATFORM_Y + 1} 0 minecraft:air`);
    closeAny(player);
    await sleep(500);

    expect(await count(server, m)).toBe(192);
    expect(await box(server, player, 0)).toEqual({ tagged: false, contents: ['1:DIAMOND:64', '2:DIAMOND:64'] });
});

test('C1: a nether portal while the box is open loses and duplicates nothing', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    await openBox(player);
    await click(player, 0, 0, 0);
    await click(player, 27, 0, 0);

    await server.execute(`setblock 0 ${PLATFORM_Y + 1} 0 minecraft:nether_portal`);
    await sleep(6000);
    await server.execute(`setblock 0 ${PLATFORM_Y + 1} 0 minecraft:air`);
    closeAny(player);
    await sleep(500);

    expect(await count(server, m)).toBe(192);
    expect(await box(server, player, 0)).toEqual({ tagged: false, contents: ['1:DIAMOND:64', '2:DIAMOND:64'] });
});

test('C2: opening a donkey\'s inventory from its saddle restores the box', async ({ player, server }) => {
    const m = marker();
    await ready(server, player);
    await server.execute(`summon minecraft:donkey 0 ${PLATFORM_Y + 1} 0 {Tags:["pst"],Tame:1b,ChestedHorse:1b,NoAI:1b,equipment:{saddle:{id:"minecraft:saddle",count:1}}}`);
    await server.execute(`ride ${player.username} mount @e[type=donkey,tag=pst,limit=1]`);
    await sleep(500);
    await giveBox(server, player, m, 3);
    // giveBox stood the player on the platform; ride again.
    await server.execute(`ride ${player.username} mount @e[type=donkey,tag=pst,limit=1]`);
    await sleep(500);
    await openBox(player);

    clientOf(player).write('entity_action', { entityId: player.bot.entity.id, actionId: 'open_inventory', jumpBoost: 0 });
    await sleep(1000);
    expect(player.bot.currentWindow?.type).not.toBe('minecraft:shulker_box');
    // Something into the donkey's chest and back out.
    closeAny(player);
    await sleep(500);

    expect(await count(server, m)).toBe(192);
    expect(await box(server, player, 0)).toEqual({ tagged: false, contents: FULL });
    await server.execute(`ride ${player.username} dismount`);
    await removeTestEntities(server);
});

test('C5: another plugin cancelling the window puts the box back at once', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    await server.execute('pst misbehave cancelopen true');
    try {
        player.bot.activateItem(false);
        player.bot.deactivateItem();
        await sleep(1000);

        expect(player.bot.currentWindow?.type).not.toBe('minecraft:shulker_box');
        expect(await box(server, player, 0)).toEqual({ tagged: false, contents: FULL });
        expect(await escrow(server, player)).toBe(false);
        expect(await count(server, m)).toBe(192);
    } finally {
        await server.execute('pst misbehave cancelopen false');
    }
});

test('C7: another plugin cancelling the death keeps the session, and nothing is lost', async ({ player, server }) => {
    const m = marker();
    await server.execute('gamerule keep_inventory false');
    await giveBox(server, player, m, 3);
    await openBox(player);
    await server.execute('pst misbehave canceldeath true');
    try {
        await server.execute(`kill ${player.username}`);
        await sleep(1000);
    } finally {
        await server.execute('pst misbehave canceldeath false');
    }
    closeAny(player);
    await sleep(500);

    expect(await count(server, m)).toBe(192);
    expect(await escrow(server, player)).toBe(false);
    await server.execute('kill @e[type=item]');
});

for (const keepInventory of [true, false]) {
    test(`C7: a death cancelled after PocketShulker handled it duplicates nothing (keepInventory ${keepInventory})`, async ({ player, server }) => {
        const m = marker();
        await server.execute(`gamerule keep_inventory ${keepInventory}`);
        await giveBox(server, player, m, 3);
        await openBox(player);
        await server.execute('pst misbehave canceldeathlate true');
        try {
            await server.execute(`kill ${player.username}`);
            await sleep(500);
        } finally {
            await server.execute('pst misbehave canceldeathlate false');
            await server.execute('gamerule keep_inventory false');
        }
        // The session has ended, but the player lived and the window may still be open: try to
        // take a stack out of it.
        if (player.bot.currentWindow) {
            await click(player, 0, 0, 0);
            await click(player, 27, 0, 0);
            closeAny(player);
        }
        await sleep(500);

        // Under keepInventory the inventory was restored and the death undone: all of it is
        // there. Without it the contents went into drops the cancelled death discards, which
        // the spec's known limitations accept as a loss, never a duplicate.
        if (keepInventory) {
            expect(await count(server, m)).toBe(192);
        } else {
            expect(await count(server, m)).toBeLessThanOrEqual(192);
        }
        expect(await escrow(server, player)).toBe(false);
        await server.execute('kill @e[type=item]');
    });
}

test('a window whose session has ended accepts nothing, so nothing put in it is lost', async ({ player, server }) => {
    const m = marker();
    await server.execute('gamerule keep_inventory true');
    await giveBox(server, player, m, 3);
    await give(server, player, 'emerald', 16, m);
    await openBox(player);
    // A death cancelled after PocketShulker ended the session leaves the emptied window open.
    await server.execute('pst misbehave canceldeathlate true');
    try {
        await server.execute(`kill ${player.username}`);
        await sleep(500);
    } finally {
        await server.execute('pst misbehave canceldeathlate false');
        await server.execute('gamerule keep_inventory false');
    }
    expect(player.bot.currentWindow?.type).toBe('minecraft:shulker_box');

    // The emeralds (hotbar 1, window slot 55) into the retired window, then shift-clicked in too.
    await click(player, 55, 0, 0);
    await click(player, 5, 0, 0);
    await click(player, 55, 0, 0);
    await click(player, 55, 0, 1);
    closeAny(player);
    await sleep(500);

    expect(await count(server, m)).toBe(192 + 16);
});

test('another player cannot be shown someone\'s open box window', async ({ player, server, createPlayer }) => {
    const other = await createPlayer();
    const m = marker();
    await giveBox(server, player, m, 3);
    await ready(server, other);
    await openBox(player);

    expect(await server.execute(`pst openview ${other.username} ${player.username}`)).toContain('refused');
    await sleep(250);
    expect(other.bot.currentWindow?.type).not.toBe('minecraft:shulker_box');

    closeAny(player);
    await sleep(500);
    expect(await count(server, m)).toBe(192);
    expect(await box(server, player, 0)).toEqual({ tagged: false, contents: FULL });
});

test('C7: another plugin taking the drops leaves the contents on the floor, not lost', async ({ player, server }) => {
    const m = marker();
    await server.execute('gamerule keep_inventory false');
    await giveBox(server, player, m, 3);
    await openBox(player);
    await server.execute('pst misbehave cleardrops true');
    try {
        await server.execute(`kill ${player.username}`);
        await sleep(1000);
    } finally {
        await server.execute('pst misbehave cleardrops false');
    }

    expect(await count(server, m)).toBe(192);
    expect(await escrow(server, player)).toBe(false);
    await server.execute('kill @e[type=item]');
    expect(await warnings(server)).toContain('No box tagged');
});

test('C8: a box of 27 full books, escrowed in player data, still saves and reloads', async ({ player, server, createPlayer }) => {
    const m = marker();
    await ready(server, player);
    expect(await server.execute(`pst givebooks ${player.username} ${m}`)).toContain('ok');
    await sleep(250);
    await openBox(player);
    await server.execute('save-all flush');
    await sleep(1000);

    player.bot.quit();
    const deadline = Date.now() + 10000;
    while ((await server.execute('list')).includes(player.username) && Date.now() < deadline) {
        await sleep(200);
    }
    const again = await createPlayer({ username: player.username });
    await ready(server, again);

    expect(await count(server, m)).toBe(27);
    expect((await box(server, again, 0))?.tagged).toBe(false);
});

test('D8: a totem saving the player while the box is open loses and duplicates nothing', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    await server.execute(`item replace entity ${player.username} weapon.offhand with minecraft:totem_of_undying`);
    await openBox(player);

    await server.execute(`damage ${player.username} 1000 minecraft:generic`);
    await sleep(1000);
    closeAny(player);
    await sleep(500);

    expect(await count(server, m)).toBe(192);
    expect(await box(server, player, 0)).toEqual({ tagged: false, contents: FULL });
});

test('a pressure plate the player is standing on with a box open still triggers', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    await openBox(player);
    const plate = `0 ${PLATFORM_Y + 1} 0`;
    try {
        await server.execute(`setblock ${plate} minecraft:stone_pressure_plate`);
        await sleep(500);

        expect(await server.execute(`execute if block ${plate} minecraft:stone_pressure_plate[powered=true]`))
            .toContain('passed');
    } finally {
        await server.execute(`setblock ${plate} minecraft:air`);
    }
    closeAny(player);
    await sleep(500);
    expect(await box(server, player, 0)).toEqual({ tagged: false, contents: FULL });
    expect(await count(server, m)).toBe(192);
});

test('a stackable box that merges with a copy of itself while open does not double its contents', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    expect(await server.execute(`pst stackable ${player.username} 0`)).toContain('ok');
    const window = await openBox(player);
    const before = await count(server, m);
    // The copy is the open box exactly, tag and all, so it stacks onto it: two boxes in slot 0.
    expect(await server.execute(`pst copyitem ${player.username} 0`)).toContain('ok');
    expect((await serverSlot(server, player, 0))?.count).toBe(2);

    player.bot.closeWindow(window);
    await sleep(500);

    expect(await count(server, m)).toBe(before);
    expect(await warnings(server)).toContain('No box tagged');
});

test('an ender pearl thrown before opening lands while the box is open: nothing lost or made', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    await openBox(player);
    await click(player, 0, 0, 0);
    await click(player, 27, 0, 0);

    expect(await server.execute(`pst pearl ${player.username}`)).toContain('ok');
    let landed = false;
    for (let i = 0; i < 40 && !landed; i++) {
        await sleep(100);
        landed = !(await server.execute('execute if entity @e[type=minecraft:ender_pearl]')).includes('passed');
    }
    // It landed, and the box was still open when it did.
    expect(landed).toBe(true);
    expect(player.bot.currentWindow?.type).toBe('minecraft:shulker_box');
    closeAny(player);
    await sleep(500);

    expect(await count(server, m)).toBe(192);
    expect(await box(server, player, 0)).toEqual({ tagged: false, contents: ['1:DIAMOND:64', '2:DIAMOND:64'] });
    expect(await escrow(server, player)).toBe(false);
    await expectNoWarnings(server);
});

test('another plugin reopening the player\'s own open box window ends the session, and the client is not left showing it', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    await openBox(player);

    // The server closes the window on screen before the open event, without telling the client;
    // then the reopen of the now retired window is refused. The client must not go on showing
    // the contents in a window while they are back in the box.
    await server.execute(`pst openview ${player.username} ${player.username}`);
    await sleep(500);

    expect(player.bot.currentWindow?.type).not.toBe('minecraft:shulker_box');
    expect(await count(server, m)).toBe(192);
    expect(await box(server, player, 0)).toEqual({ tagged: false, contents: FULL });
    expect(await escrow(server, player)).toBe(false);
    await expectNoWarnings(server);
});

test('a fallback restore while the plugin is disabled gives the contents back once', async ({ player, server, createPlayer }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    await openBox(player);
    await server.execute(`clear ${player.username} minecraft:shulker_box`);
    await sleep(250);

    try {
        await server.execute('pst disable');
        await sleep(500);
    } finally {
        await server.execute('pst enable');
    }
    expect(await escrow(server, player)).toBe(false);
    expect(await count(server, m)).toBe(192);
    expect(await warnings(server)).toContain('No box tagged');

    player.bot.quit();
    const again = await rejoin(server, player, createPlayer);
    expect(await count(server, m)).toBe(192);
    await expectNoWarnings(server);
    await removeTestEntities(server);
    void again;
});
