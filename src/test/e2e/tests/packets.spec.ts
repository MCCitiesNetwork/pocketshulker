import { test, expect, sleep, type PlayerWrapper, type ServerWrapper } from '@plugwright/runner';
import { Vec3 } from 'vec3';
import { FULL, PLATFORM_Y, box, clientOf, count, escrow, expectNoWarnings, give, giveBox, itemJson, marker, openBox, ready, removeTestEntities } from './support/boxes.js';

/*
 * Packets a normal client does not send with a box window on screen: what a modified client sends.
 * (A normal client sends some of them between the right-click and the window arriving;
 * clientview.spec.ts covers that moment.)
 * Each test checks conservation over the whole test and that the box ends untagged in slot 0.
 * The box is in hotbar 0 (window slot 54) with 3 marked stacks; 16 marked emeralds in hotbar 1.
 */

const NOWHERE = { x: 0, y: 0, z: 0 };

interface Setup {
    m: string;
    window: any;
    before: number;
}

async function setup(server: ServerWrapper, player: PlayerWrapper, open = true): Promise<Setup> {
    const m = marker();
    await giveBox(server, player, m, 3);
    await give(server, player, 'emerald', 16, m);
    const before = await count(server, m);
    const window = open ? await openBox(player) : null;
    return { m, window, before };
}

function send(player: PlayerWrapper, name: string, params: object): void {
    clientOf(player).write(name, params);
}

function rawClick(player: PlayerWrapper, windowId: number, slot: number, button = 0, mode = 0,
                  stateId = -1, cursorItem?: object, changedSlots: object[] = []): void {
    send(player, 'window_click', { windowId, stateId, slot, mouseButton: button, mode, changedSlots, cursorItem });
}

/** Closes whatever is open, then checks nothing was made or lost and the box is home and untagged. */
async function finish(server: ServerWrapper, player: PlayerWrapper, s: Setup, contents: string[] | null = FULL): Promise<void> {
    if (player.bot.currentWindow) {
        player.bot.closeWindow(player.bot.currentWindow);
    }
    await sleep(500);
    expect(await count(server, s.m)).toBe(s.before);
    const state = await box(server, player, 0);
    expect(state?.tagged).toBe(false);
    if (contents !== null) {
        expect(state?.contents).toEqual(contents);
    }
    expect(await escrow(server, player)).toBe(false);
    await expectNoWarnings(server);
}

async function heldSlot(server: ServerWrapper, player: PlayerWrapper): Promise<string> {
    return server.execute(`data get entity ${player.username} SelectedItemSlot`);
}

test('dropping the held box by packet, one or the stack, is refused', async ({ player, server }) => {
    const s = await setup(server, player);
    send(player, 'block_dig', { status: 4, location: NOWHERE, face: 0, sequence: 0 });
    send(player, 'block_dig', { status: 3, location: NOWHERE, face: 0, sequence: 0 });
    await sleep(500);
    expect((await box(server, player, 0))?.tagged).toBe(true);
    await finish(server, player, s);
});

test('swapping hands by packet is refused', async ({ player, server }) => {
    const s = await setup(server, player);
    send(player, 'block_dig', { status: 6, location: NOWHERE, face: 0, sequence: 0 });
    await sleep(500);
    expect((await box(server, player, 0))?.tagged).toBe(true);
    await finish(server, player, s);
});

test('changing the held slot by packet is refused, and using the new slot opens nothing', async ({ player, server }) => {
    const s = await setup(server, player);
    send(player, 'held_item_slot', { slotId: 4 });
    send(player, 'use_item', { hand: 0, sequence: 0, rotation: { x: 0, y: 0 } });
    await sleep(500);
    expect(await heldSlot(server, player)).toMatch(/: 0$/m);
    await finish(server, player, s);
});

test('using the item again while open opens no second session', async ({ player, server }) => {
    const s = await setup(server, player);
    const id = s.window.id;
    for (let i = 0; i < 3; i++) {
        send(player, 'use_item', { hand: 0, sequence: 0, rotation: { x: 0, y: 0 } });
        send(player, 'use_item', { hand: 1, sequence: 0, rotation: { x: 0, y: 0 } });
    }
    await sleep(500);
    expect(player.bot.currentWindow?.id).toBe(id);
    await finish(server, player, s);
});

test('using the box on a block by packet places nothing', async ({ player, server }) => {
    const s = await setup(server, player);
    send(player, 'block_place', {
        hand: 0, location: { x: 1, y: PLATFORM_Y, z: 0 }, direction: 1,
        cursorX: 0.5, cursorY: 1, cursorZ: 0.5, insideBlock: false, worldBorderHit: false, sequence: 0,
    });
    await sleep(500);
    expect(player.bot.blockAt(new Vec3(1, PLATFORM_Y + 1, 0))?.name).toBe('air');
    await finish(server, player, s);
});

for (const target of ['armor_stand', 'item_frame', 'glow_item_frame', 'allay']) {
    test(`interacting with ${target === 'allay' ? 'an' : 'a'} ${target} by packet hands it nothing`, async ({ player, server }) => {
        // An armour stand with arms: one without refuses a box in the hand by itself, so the
        // test would pass whether or not the lock held.
        const extra = target.endsWith('item_frame') ? ',Facing:1b' : target === 'allay' ? ',NoAI:1b' : ',ShowArms:1b';
        await ready(server, player);
        await server.execute(`summon minecraft:${target} 1 ${PLATFORM_Y + 1} 0 {Tags:["pst"]${extra}}`);
        const s = await setup(server, player);
        await sleep(500);
        const entity = Object.values(player.bot.entities).find((e: any) => e.name === target) as any;
        expect(entity).toBeDefined();

        for (const sneaking of [false, true]) {
            send(player, 'use_entity', { target: entity.id, hand: 0, location: { x: 0, y: 0.5, z: 0 }, sneaking });
            send(player, 'use_entity', { target: entity.id, hand: 1, location: { x: 0, y: 0.5, z: 0 }, sneaking });
        }
        await sleep(500);
        expect((await box(server, player, 0))?.tagged).toBe(true);
        await finish(server, player, s);
        await removeTestEntities(server);
    });
}

test('pick block and pick entity by packet do not move the open box', async ({ player, server }) => {
    await ready(server, player);
    await server.execute(`setblock 2 ${PLATFORM_Y + 1} 0 minecraft:stone`);
    await server.execute(`summon minecraft:armor_stand 1 ${PLATFORM_Y + 1} 1 {Tags:["pst"]}`);
    const s = await setup(server, player);
    // A full hotbar (box, emeralds, then seven stacks of dirt), and the picked items waiting in
    // the main inventory: picking one swaps it into the selected slot, which holds the box.
    await server.execute(`give ${player.username} minecraft:dirt 448`);
    await server.execute(`give ${player.username} minecraft:stone 1`);
    await server.execute(`give ${player.username} minecraft:armor_stand 1`);
    await sleep(500);
    const stand = Object.values(player.bot.entities).find((e: any) => e.name === 'armor_stand') as any;

    send(player, 'pick_item_from_block', { position: { x: 2, y: PLATFORM_Y + 1, z: 0 }, includeData: false });
    send(player, 'pick_item_from_entity', { entityId: stand.id, includeData: false });
    await sleep(500);

    expect(await heldSlot(server, player)).toMatch(/: 0$/m);
    expect((await box(server, player, 0))?.tagged).toBe(true);
    await finish(server, player, s);
    await server.execute(`setblock 2 ${PLATFORM_Y + 1} 0 minecraft:air`);
    await removeTestEntities(server);
});

test('using the box on a decorated pot, a shelf, a crafter and a chiseled bookshelf by packet leaves it in hand', async ({ player, server }) => {
    await ready(server, player);
    const blocks = ['decorated_pot', 'oak_shelf', 'crafter', 'chiseled_bookshelf'];
    for (const [i, block] of blocks.entries()) {
        await server.execute(`setblock ${i - 2} ${PLATFORM_Y + 1} 2 minecraft:${block}`);
    }
    const s = await setup(server, player);
    for (const [i] of blocks.entries()) {
        send(player, 'block_place', {
            hand: 0, location: { x: i - 2, y: PLATFORM_Y + 1, z: 2 }, direction: 2,
            cursorX: 0.5, cursorY: 0.5, cursorZ: 0, insideBlock: false, worldBorderHit: false, sequence: 0,
        });
    }
    await sleep(500);
    expect((await box(server, player, 0))?.tagged).toBe(true);
    await finish(server, player, s);
    await server.execute(`fill -2 ${PLATFORM_Y + 1} 2 1 ${PLATFORM_Y + 1} 2 minecraft:air`);
});

test('a click on a window id that is not open is ignored', async ({ player, server }) => {
    const s = await setup(server, player);
    rawClick(player, s.window.id + 1, 0);
    rawClick(player, s.window.id + 1, 30);
    await sleep(500);
    await finish(server, player, s);
});

test('clicks with a stale state id are resynced, not trusted', async ({ player, server }) => {
    const s = await setup(server, player);
    rawClick(player, s.window.id, 0, 0, 0, -5);
    rawClick(player, s.window.id, 30, 0, 0, 12345);
    await sleep(500);
    await finish(server, player, s, null);
});

test('a click against the box window after it closed moves nothing', async ({ player, server }) => {
    const s = await setup(server, player);
    const id = s.window.id;
    player.bot.closeWindow(s.window);
    await sleep(500);
    rawClick(player, id, 0);
    rawClick(player, id, 27);
    rawClick(player, id, 0, 0, 1);
    await finish(server, player, s);
});

test('a hundred clicks in one burst, with no waiting, make and lose nothing', async ({ player, server }) => {
    const s = await setup(server, player);
    for (let i = 0; i < 50; i++) {
        rawClick(player, s.window.id, i % 3, 0, 0);
        rawClick(player, s.window.id, 27 + (i % 5), 0, 0);
    }
    await sleep(1500);
    await finish(server, player, s, null);
});

test('twenty open requests in one burst open one session', async ({ player, server }) => {
    const s = await setup(server, player, false);
    for (let i = 0; i < 20; i++) {
        send(player, 'use_item', { hand: 0, sequence: i, rotation: { x: 0, y: 0 } });
    }
    await sleep(1000);
    expect(player.bot.currentWindow?.type).toBe('minecraft:shulker_box');
    await finish(server, player, s);
});

test('a click that claims items the player does not have creates nothing', async ({ player, server }) => {
    const s = await setup(server, player);
    const diamond = player.bot.registry.itemsByName.diamond.id;
    const forged = { itemId: diamond, itemCount: 64, components: [], removeComponents: [] };
    rawClick(player, s.window.id, 5, 0, 0, -1, forged, [{ location: 5, item: forged }]);
    rawClick(player, s.window.id, 6, 0, 0, -1, undefined, [{ location: 6, item: forged }]);
    rawClick(player, s.window.id, 30, 0, 0, -1, forged);
    await sleep(500);
    await finish(server, player, s, null);
});

test('clicks at slots outside the window move nothing', async ({ player, server }) => {
    const s = await setup(server, player);
    for (const slot of [63, 64, 1000, -2, -1000, 32767]) {
        rawClick(player, s.window.id, slot);
    }
    await sleep(500);
    if (player.bot.entity) {
        await finish(server, player, s);
    } else {
        expect(await count(server, s.m)).toBe(s.before);
    }
});

test('a close for a window that was never opened still ends the session once', async ({ player, server }) => {
    const s = await setup(server, player);
    send(player, 'close_window', { windowId: 99 });
    await sleep(500);
    send(player, 'close_window', { windowId: s.window.id });
    await sleep(500);
    await finish(server, player, s);
});

test('a survival client writing its own inventory slots is ignored', async ({ player, server }) => {
    const s = await setup(server, player);
    const before = await itemJson(server, player, 0);
    // Slot 36 is hotbar 0 in the player's own window, where the box is.
    send(player, 'set_creative_slot', { slot: 36, item: { itemCount: 0 } });
    send(player, 'set_creative_slot', { slot: 37, item: { itemCount: 0 } });
    await sleep(500);
    expect(await itemJson(server, player, 0)).toBe(before);
    await finish(server, player, s);
});

test('recipe-book placement into the box or the player window moves nothing', async ({ player, server }) => {
    const s = await setup(server, player);
    for (const windowId of [0, s.window.id]) {
        for (let recipeId = 0; recipeId < 5; recipeId++) {
            send(player, 'craft_recipe_request', { windowId, recipeId, makeAll: true });
        }
    }
    await sleep(500);
    await finish(server, player, s);
});

test('a dead player using the box, before respawning, opens nothing', async ({ player, server }) => {
    await server.execute('gamerule keep_inventory true');
    try {
        const s = await setup(server, player, false);
        // Sent as the death reaches the client, ahead of the bot's own automatic respawn.
        let sent = false;
        clientOf(player).prependListener('update_health', (packet: any) => {
            if (packet.health <= 0 && !sent) {
                sent = true;
                for (let i = 0; i < 3; i++) {
                    send(player, 'use_item', { hand: 0, sequence: i, rotation: { x: 0, y: 0 } });
                }
            }
        });
        await server.execute(`kill ${player.username}`);
        await sleep(1500);

        expect(sent).toBe(true);
        expect(player.bot.currentWindow?.type).not.toBe('minecraft:shulker_box');
        await finish(server, player, s);
    } finally {
        await server.execute('gamerule keep_inventory false');
    }
});
