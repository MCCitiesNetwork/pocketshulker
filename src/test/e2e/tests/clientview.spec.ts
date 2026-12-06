import { test, expect, sleep, type PlayerWrapper, type ServerWrapper } from '@plugwright/runner';
import { FULL, PLATFORM_Y, box, clientOf, clientSlot, count, escrow, expectClientMatchesServer, expectNoWarnings, warnings, giveBox, marker, openBox, ready, rejoin, removeTestEntities, serverSlot } from './support/boxes.js';

/*
 * What the player sees. The other specs check the server: where every item is, and that none
 * was made or lost. These check that the client was told the same thing, because a client that
 * shows an item the server does not have (or hides one it does) is wrong until the slot is
 * touched again, and players read that as a dupe.
 *
 * A real client predicts some actions before the server answers: when it drops the held item it
 * empties the slot itself, and the server, knowing that, sends nothing back for it. The bot does
 * not predict, so each test that sends such an action also applies the client's prediction to
 * the bot's own copy of its inventory. A control without a box session shows that the
 * emulation, not the plugin, is not what a failure measures.
 */

const NOWHERE = { x: 0, y: 0, z: 0 };

function send(player: PlayerWrapper, name: string, params: object): void {
    clientOf(player).write(name, params);
}

/** The drop key pressed on the held item: what the client sends, and what it predicts. */
function dropHeldStack(player: PlayerWrapper): void {
    send(player, 'block_dig', { status: 3, location: NOWHERE, face: 0, sequence: 0 });
    (player.bot.inventory as any).updateSlot(36 + player.bot.quickBarSlot, null);
}

/** Right-click on air. The client predicts nothing: the window is the server's answer. */
function useHeld(player: PlayerWrapper): void {
    send(player, 'use_item', { hand: 0, sequence: 0, rotation: { x: 0, y: 0 } });
}

/** The swap-hands key. The client waits for the server to move the items. */
function swapHands(player: PlayerWrapper): void {
    send(player, 'block_dig', { status: 6, location: NOWHERE, face: 0, sequence: 0 });
}

/** Scrolling to another hotbar slot: the client switches at once and tells the server. */
function selectSlot(player: PlayerWrapper, slot: number): void {
    send(player, 'held_item_slot', { slotId: slot });
    (player.bot as any).quickBarSlot = slot;
}

/** Placing the held block on the platform beside the player: the client places it and empties the slot itself. */
function placeHeld(player: PlayerWrapper): void {
    send(player, 'block_place', {
        hand: 0, location: { x: 1, y: PLATFORM_Y, z: 0 }, direction: 1,
        cursorX: 0.5, cursorY: 1, cursorZ: 0.5, insideBlock: false, worldBorderHit: false, sequence: 1,
    });
    (player.bot.inventory as any).updateSlot(36 + player.bot.quickBarSlot, null);
}

/** The window the server opened, once it has arrived. */
async function boxWindow(player: PlayerWrapper): Promise<any> {
    for (let i = 0; i < 40 && player.bot.currentWindow?.type !== 'minecraft:shulker_box'; i++) {
        await sleep(50);
    }
    expect(player.bot.currentWindow?.type).toBe('minecraft:shulker_box');
    return player.bot.currentWindow;
}

/** After the box is closed: home, full, untagged, and the client sees the same. */
async function expectHomeAndSeen(server: ServerWrapper, player: PlayerWrapper, m: string, before: number, ...slots: number[]): Promise<void> {
    await expectClientMatchesServer(server, player, 0, ...slots);
    const state = await box(server, player, 0);
    expect(state?.tagged).toBe(false);
    expect(state?.contents).toEqual(FULL);
    expect(await escrow(server, player)).toBe(false);
    expect(await count(server, m)).toBe(before);
    await expectNoWarnings(server);
}

// The box refilled on every way a session ends that is not a death: the client must see it.

test('after a close, the client sees the box refilled and untagged', async ({ player, server }) => {
    await giveBox(server, player, marker(), 3);
    const window = await openBox(player);
    await player.bot.clickWindow(0, 0, 0);
    await player.bot.clickWindow(27, 0, 0);
    player.bot.closeWindow(window);

    await expectClientMatchesServer(server, player, 0, 9);
    expect(clientSlot(player, 0)?.contents).toEqual(['1:DIAMOND:64', '2:DIAMOND:64']);
});

test('after a close from the off hand, the client sees the box refilled there', async ({ player, server }) => {
    await giveBox(server, player, marker(), 2);
    await server.execute(`item replace entity ${player.username} weapon.offhand from entity ${player.username} hotbar.0`);
    await server.execute(`item replace entity ${player.username} hotbar.0 with air`);
    await sleep(250);
    player.bot.closeWindow(await openBox(player, true));

    await expectClientMatchesServer(server, player, 40);
    expect(clientSlot(player, 40)?.contents).toEqual(['0:DIAMOND:64', '1:DIAMOND:64']);
});

test('after recovery on join, the client sees the box refilled', async ({ player, server, createPlayer }) => {
    const m = marker();
    await giveBox(server, player, m, 0);
    expect(await server.execute(`pst plantescrow ${player.username} ${m} 2`)).toContain('ok');
    player.bot.quit();
    const again = await rejoin(server, player, createPlayer);

    await expectClientMatchesServer(server, again, 0);
    expect(clientSlot(again, 0)?.contents).toEqual(['0:DIAMOND:64', '1:DIAMOND:64']);
    expect(await warnings(server)).toContain('had a box open when the server last stopped');
});

test('after the plugin is disabled with a box open, the client sees the box refilled', async ({ player, server }) => {
    await giveBox(server, player, marker(), 2);
    await openBox(player);
    try {
        await server.execute('pst disable');
        await expectClientMatchesServer(server, player, 0);
        expect(clientSlot(player, 0)?.contents).toEqual(['0:DIAMOND:64', '1:DIAMOND:64']);
    } finally {
        await server.execute('pst enable');
    }
});

// Closing, then pressing a key, faster than a tick: the server handles both in one go.

test('control: closing a chest and dropping the held item in the same moment leaves the client right', async ({ player, server }) => {
    await giveBox(server, player, marker(), 2);
    await ready(server, player);
    await server.execute(`pst openchest ${player.username}`);
    await sleep(500);
    player.bot.closeWindow(player.bot.currentWindow!);
    dropHeldStack(player);

    await expectClientMatchesServer(server, player, 0);
    expect(clientSlot(player, 0)).toBeNull();
    await removeTestEntities(server);
});

test('closing the box and dropping it in the same moment leaves the client right', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    const window = await openBox(player);
    await player.bot.clickWindow(0, 0, 0);
    await player.bot.clickWindow(27, 0, 0);
    await sleep(250);
    const before = await count(server, m);

    player.bot.closeWindow(window);
    dropHeldStack(player);

    // Less than the two seconds before a player can pick up what they dropped.
    await expectClientMatchesServer(server, player, 0);
    expect(await serverSlot(server, player, 0)).toBeNull();
    expect(await server.execute('pst groundboxes')).toContain('tagged=false contents=[1:DIAMOND:64,2:DIAMOND:64]');
    expect(await count(server, m)).toBe(before);
    await removeTestEntities(server);
});

// Opening.

test('when another plugin refuses the window, the client sees the box as it was', async ({ player, server }) => {
    await giveBox(server, player, marker(), 3);
    await server.execute('pst misbehave cancelopen true');
    try {
        player.bot.activateItem(false);
        player.bot.deactivateItem();
        await sleep(1000);

        expect(player.bot.currentWindow?.type).not.toBe('minecraft:shulker_box');
        await expectClientMatchesServer(server, player, 0);
        expect(clientSlot(player, 0)?.tagged).toBe(false);
    } finally {
        await server.execute('pst misbehave cancelopen false');
    }
});

test('a fallback restore followed by a drop in the same moment leaves the client right', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    const window = await openBox(player);
    // The box leaves by a path no lock covers, so closing gives the contents back loose, into the
    // first free slots: the hand first.
    await server.execute(`clear ${player.username} minecraft:shulker_box`);
    await sleep(250);
    const before = await count(server, m);

    player.bot.closeWindow(window);
    dropHeldStack(player);

    await expectClientMatchesServer(server, player, 0, 1, 2);
    expect(await count(server, m)).toBe(before);
    await removeTestEntities(server);
    expect(await warnings(server)).toContain('No box tagged');
});

// The latency gap: keys pressed after the right-click, before the window has reached the client.
// The server opens the box first, so each key meets the locks; the client, which had predicted
// the key, must be put right.

for (const [name, press, also] of [
    ['the drop key', dropHeldStack, []],
    ['the swap-hands key', swapHands, [40]],
] as const) {
    test(`a right-click then ${name} before the window arrives leaves the box home, and the client right`, async ({ player, server }) => {
        const m = marker();
        await giveBox(server, player, m, 3);
        await ready(server, player);
        const before = await count(server, m);

        useHeld(player);
        press(player);
        const window = await boxWindow(player);
        await expectClientMatchesServer(server, player, 0, ...also);
        player.bot.closeWindow(window);

        await expectHomeAndSeen(server, player, m, before, ...also);
        await removeTestEntities(server);
    });
}

test('a right-click then a scroll before the window arrives keeps the box selected, on both sides', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    await ready(server, player);
    const before = await count(server, m);

    useHeld(player);
    selectSlot(player, 4);
    const window = await boxWindow(player);
    await sleep(500);
    expect(player.bot.quickBarSlot).toBe(0);
    player.bot.closeWindow(window);

    await expectHomeAndSeen(server, player, m, before);
});

// The same keys inside the window, sent by packet: only a modified client does this, but it must
// still end with the client shown what the server has.

for (const [name, press, also] of [
    ['the drop key', dropHeldStack, []],
    ['the swap-hands key', swapHands, [40]],
] as const) {
    test(`${name} sent while the box is open leaves the client right`, async ({ player, server }) => {
        const m = marker();
        await giveBox(server, player, m, 3);
        const before = await count(server, m);
        const window = await openBox(player);

        press(player);
        await expectClientMatchesServer(server, player, 0, ...also);
        player.bot.closeWindow(window);

        await expectHomeAndSeen(server, player, m, before, ...also);
        await removeTestEntities(server);
    });
}

test('a scroll sent while the box is open is put back on the client', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    const before = await count(server, m);
    const window = await openBox(player);

    selectSlot(player, 4);
    await sleep(500);
    expect(player.bot.quickBarSlot).toBe(0);
    player.bot.closeWindow(window);

    await expectHomeAndSeen(server, player, m, before);
});

// Closing, then a key in the same tick: the session has ended, so the key acts on the refilled
// box, and the client must see where it went.

test('closing the box and swapping hands in the same moment leaves the client right', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    const window = await openBox(player);
    const before = await count(server, m);

    player.bot.closeWindow(window);
    swapHands(player);

    await expectClientMatchesServer(server, player, 0, 40);
    const state = await box(server, player, 40);
    expect(state?.tagged).toBe(false);
    expect(state?.contents).toEqual(FULL);
    expect(await count(server, m)).toBe(before);
});

test('closing the box and scrolling away in the same moment leaves the client right', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    const window = await openBox(player);
    const before = await count(server, m);

    player.bot.closeWindow(window);
    selectSlot(player, 4);

    await expectHomeAndSeen(server, player, m, before);
    expect(player.bot.quickBarSlot).toBe(4);
});

test('closing the box and placing it in the same moment places it full, and the client sees it gone', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    const window = await openBox(player);
    const before = await count(server, m);

    try {
        player.bot.closeWindow(window);
        placeHeld(player);

        await expectClientMatchesServer(server, player, 0);
        expect(clientSlot(player, 0)).toBeNull();
        expect(await server.execute(`data get block 1 ${PLATFORM_Y + 1} 0 Items[2].count`)).toMatch(/: 64$/m);
        expect(await count(server, m)).toBe(before);
    } finally {
        await server.execute(`setblock 1 ${PLATFORM_Y + 1} 0 minecraft:air`);
        await removeTestEntities(server);
    }
});
