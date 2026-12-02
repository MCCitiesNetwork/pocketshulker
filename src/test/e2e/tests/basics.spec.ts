import { test, expect, sleep, type PlayerWrapper, type ServerWrapper } from '@plugwright/runner';
import { Vec3 } from 'vec3';
import { PLATFORM_Y, box, conserved, count, escrow, give, giveBox, itemJson, marker, openBox, opensOnUse, opensOnUseWithin, ready } from './support/boxes.js';

/*
 * Opening and closing. The box arrives in hotbar slot 0, which is Bukkit inventory slot 0 and
 * window slot 54 while a box window is open (0-26 the box, 27-53 the main inventory, 54-62 the
 * hotbar).
 */

/**
 * The second half of every "does not open" test: an ordinary box in the same bot's hand does
 * open. Without it, a refusal test also passes for a bot that could not open anything.
 */
async function anOrdinaryBoxStillOpens(server: ServerWrapper, player: PlayerWrapper): Promise<void> {
    await server.execute(`clear ${player.username}`);
    await giveBox(server, player, marker(), 1);
    await openBox(player);
}

test('opening shows the contents and leaves the box empty, tagged and escrowed', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 3);

    const window = await openBox(player);

    for (const slot of [0, 1, 2]) {
        expect(window.slots[slot]?.name).toBe('diamond');
        expect(window.slots[slot]?.count).toBe(64);
    }
    expect(window.slots[3]).toBeNull();
    expect(await box(server, player, 0)).toEqual({ tagged: true, contents: [] });
    expect(await escrow(server, player)).toBe(true);
    // In the view only, not also in the box.
    expect(await count(server, m)).toBe(192);
});

test('items taken out stay out, items put in stay in, and nothing else changes', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 2);
    await give(server, player, 'emerald', 5, m);

    await conserved(server, m, async () => {
        const window = await openBox(player);
        // A stack of diamonds from box slot 0 to the first main-inventory slot.
        await player.bot.clickWindow(0, 0, 0);
        await player.bot.clickWindow(27, 0, 0);
        // The emeralds, in hotbar slot 1 (window 55), into box slot 10.
        await player.bot.clickWindow(55, 0, 0);
        await player.bot.clickWindow(10, 0, 0);
        player.bot.closeWindow(window);
        await sleep(500);
    });

    expect(await box(server, player, 0)).toEqual({ tagged: false, contents: ['1:DIAMOND:64', '10:EMERALD:5'] });
    expect(await escrow(server, player)).toBe(false);

    const again = await openBox(player);
    expect(again.slots[0]).toBeNull();
    expect(again.slots[1]?.name).toBe('diamond');
    expect(again.slots[10]?.name).toBe('emerald');
    expect(again.slots[10]?.count).toBe(5);
});

test('a box opens from the off hand and is restored there', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 1);
    await server.execute(`item replace entity ${player.username} weapon.offhand from entity ${player.username} hotbar.0`);
    await server.execute(`item replace entity ${player.username} hotbar.0 with air`);
    await sleep(250);

    await conserved(server, m, async () => {
        const window = await openBox(player, true);
        expect(window.slots[0]?.name).toBe('diamond');
        // Bukkit's off-hand slot is 40.
        expect((await box(server, player, 40))?.tagged).toBe(true);
        player.bot.closeWindow(window);
        await sleep(500);
    });

    expect(await box(server, player, 40)).toEqual({ tagged: false, contents: ['0:DIAMOND:64'] });
});

test('a box reopened within half a second of opening does not open; after it, it does', async ({ player, server }) => {
    await giveBox(server, player, marker(), 1);

    const window = await openBox(player);
    player.bot.closeWindow(window);
    expect(await opensOnUseWithin(player, 200)).toBe(false);

    await sleep(600);
    await openBox(player);
});

test('the window is titled with the box\'s custom name', async ({ player, server }) => {
    await giveBox(server, player, marker(), 1, 'Loot');

    const window = await openBox(player);

    expect(JSON.stringify(window.title)).toContain('Loot');
});

for (const [kind, prepare] of [
    ['a new box', async (server: ServerWrapper, player: PlayerWrapper) => {
        await ready(server, player);
        await server.execute(`give ${player.username} shulker_box`);
    }],
    ['a named box', async (server: ServerWrapper, player: PlayerWrapper) => {
        await giveBox(server, player, marker(), 2, 'Named');
    }],
    ['a full box', async (server: ServerWrapper, player: PlayerWrapper) => {
        await giveBox(server, player, marker(), 27);
    }],
] as const) {
    test(`${kind} opened and closed unchanged is exactly what it was`, async ({ player, server }) => {
        await prepare(server, player);
        await sleep(250);
        const before = await itemJson(server, player, 0);
        expect(before).toMatch(/^sha256:/);
        expect(await box(server, player, 0)).not.toBeNull();

        const window = await openBox(player);
        player.bot.closeWindow(window);
        await sleep(500);

        expect(await itemJson(server, player, 0)).toBe(before);
    });
}

test('right-clicking a block places the box instead of opening it', async ({ player, server }) => {
    await giveBox(server, player, marker(), 1);

    const floor = player.bot.blockAt(new Vec3(1, PLATFORM_Y, 0));
    expect(floor?.name).toBe('stone');
    await player.bot.placeBlock(floor!, new Vec3(0, 1, 0)).catch(() => undefined);
    await sleep(500);

    expect(player.bot.currentWindow?.type).not.toBe('minecraft:shulker_box');
    expect(player.bot.blockAt(new Vec3(1, PLATFORM_Y + 1, 0))?.name).toBe('shulker_box');
    await server.execute(`setblock 1 ${PLATFORM_Y + 1} 0 minecraft:air`);
});

test('a locked box does not open', async ({ player, server }) => {
    await ready(server, player);
    await server.execute(`give ${player.username} shulker_box[lock={items:"minecraft:stick"}]`);
    await sleep(250);

    expect(await opensOnUse(player)).toBe(false);
    await anOrdinaryBoxStillOpens(server, player);
});

test('a box with an unrolled loot table does not open', async ({ player, server }) => {
    await ready(server, player);
    await server.execute(`give ${player.username} shulker_box[container_loot={loot_table:"minecraft:chests/simple_dungeon"}]`);
    await sleep(250);

    expect(await opensOnUse(player)).toBe(false);
    await anOrdinaryBoxStillOpens(server, player);
});

test('a box holding items past its 27th slot does not open, and keeps them', async ({ player, server }) => {
    await ready(server, player);
    // The container component allows slots up to 255; a placed box only has 27. Opening this
    // one would leave nowhere in the window for the item in slot 30.
    await server.execute(`give ${player.username} shulker_box[container=[{slot:0,item:{id:"minecraft:emerald",count:1}},{slot:30,item:{id:"minecraft:diamond",count:1}}]]`);
    await sleep(250);
    const before = await itemJson(server, player, 0);
    expect(await server.execute(`data get entity ${player.username} Inventory[{Slot:0b}].components."minecraft:container"[1].slot`))
        .toContain('30');

    expect(await opensOnUse(player)).toBe(false);
    expect(await itemJson(server, player, 0)).toBe(before);
    await anOrdinaryBoxStillOpens(server, player);
});

test('a stack of two boxes does not open', async ({ player, server }) => {
    await ready(server, player);
    // Boxes do not stack in vanilla, but a command or another plugin can make a stack.
    await server.execute(`give ${player.username} shulker_box[max_stack_size=64] 2`);
    await sleep(250);

    expect(await opensOnUse(player)).toBe(false);
    await anOrdinaryBoxStillOpens(server, player);
});

test('a player without pocketshulker.use cannot open a box', async ({ player, server }) => {
    await server.execute(`pst perm ${player.username} pocketshulker.use false`);
    await giveBox(server, player, marker(), 1);

    expect(await opensOnUse(player)).toBe(false);
    expect((await box(server, player, 0))?.tagged).toBe(false);

    await server.execute(`pst perm ${player.username} pocketshulker.use true`);
    await openBox(player);
});
