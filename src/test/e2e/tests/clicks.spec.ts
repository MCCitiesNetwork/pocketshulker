import { test, expect, sleep, type PlayerWrapper, type ServerWrapper } from '@plugwright/runner';
import { FULL, box, clientOf, count, expectNoWarnings, give, giveBox, marker, openBox, type BoxState } from './support/boxes.js';

/*
 * Every click mode, against the open box and against its contents. Window slots while a box is
 * open: 0-26 the box's contents, 27-53 the main inventory (Bukkit 9-35), 54-62 the hotbar
 * (Bukkit 0-8). The box sits in hotbar 0, window slot 54; 16 marked emeralds sit in hotbar 1,
 * window slot 55.
 *
 * Modes: 0 pickup, 1 shift, 2 swap with a hotbar key (button 0-8) or the off hand (button 40),
 * 3 clone, 4 throw (button 0 one, 1 the stack), 5 drag, 6 double-click collect.
 *
 * Every test checks conservation over the whole test, and that the box never left slot 0.
 */

const BOX = 54;
const EMERALDS = 55;

interface Setup {
    m: string;
    window: any;
    before: number;
}

/** The box and emeralds, then `prepare` for anything else the test needs, then the box opened. */
async function setup(server: ServerWrapper, player: PlayerWrapper,
                     prepare: (m: string) => Promise<void> = async () => undefined): Promise<Setup> {
    const m = marker();
    await giveBox(server, player, m, 3);
    await give(server, player, 'emerald', 16, m);
    await prepare(m);
    const before = await count(server, m);
    const window = await openBox(player);
    return { m, window, before };
}

/** A click the server may refuse; mineflayer rejects its promise when it does. */
async function click(player: PlayerWrapper, slot: number, button: number, mode: number): Promise<void> {
    await player.bot.clickWindow(slot, button, mode).catch(() => undefined);
    await sleep(100);
}

/**
 * The off-hand key (mode 2, button 40) over a slot, sent as the packet itself: the bot's own
 * click model rejects button 40 before sending anything, so through it these tests sent nothing.
 */
async function offHandKey(player: PlayerWrapper, slot: number): Promise<void> {
    const window: any = player.bot.currentWindow;
    clientOf(player).write('window_click', {
        windowId: window.id, stateId: window.stateId ?? -1, slot, mouseButton: 40, mode: 2, changedSlots: [], cursorItem: undefined,
    });
    await sleep(100);
}

/** Closes the window and returns the box as it ended up, after checking nothing was made or lost. */
async function finish(server: ServerWrapper, player: PlayerWrapper, s: Setup): Promise<BoxState | null> {
    if (player.bot.currentWindow) {
        player.bot.closeWindow(player.bot.currentWindow);
    }
    await sleep(500);
    expect(await count(server, s.m)).toBe(s.before);
    const state = await box(server, player, 0);
    expect(state).not.toBeNull();
    expect(state!.tagged).toBe(false);
    await expectNoWarnings(server);
    return state;
}

test('mode 0: picking up the open box, left or right, is refused', async ({ player, server }) => {
    const s = await setup(server, player);
    await click(player, BOX, 0, 0);
    await click(player, 30, 0, 0);
    await click(player, BOX, 1, 0);
    await click(player, 31, 0, 0);
    expect((await finish(server, player, s))?.contents).toEqual(FULL);
});

test('mode 0: putting an item down onto the open box is refused', async ({ player, server }) => {
    const s = await setup(server, player);
    await click(player, EMERALDS, 0, 0);
    await click(player, BOX, 0, 0);
    await click(player, EMERALDS, 0, 0);
    expect((await finish(server, player, s))?.contents).toEqual(FULL);
});

test('mode 0: moving contents in and out of the box works', async ({ player, server }) => {
    const s = await setup(server, player);
    await click(player, 0, 0, 0);
    await click(player, 27, 0, 0);
    await click(player, EMERALDS, 0, 0);
    await click(player, 20, 0, 0);
    expect((await finish(server, player, s))?.contents).toEqual(['1:DIAMOND:64', '2:DIAMOND:64', '20:EMERALD:16']);
});

test('mode 1: shift-clicking the open box is refused; shift-clicking its contents moves them', async ({ player, server }) => {
    const s = await setup(server, player);
    await click(player, BOX, 0, 1);
    await click(player, 2, 0, 1);
    expect((await finish(server, player, s))?.contents).toEqual(['0:DIAMOND:64', '1:DIAMOND:64']);
});

test('mode 2: number keys cannot move the box in or out of its hotbar slot', async ({ player, server }) => {
    const s = await setup(server, player);
    // Hotbar 0 holds the box: key 1 on an empty box slot, and on a full one.
    await click(player, 5, 0, 2);
    await click(player, 0, 0, 2);
    // The box's own slot, swapped to another hotbar key.
    await click(player, BOX, 3, 2);
    expect((await finish(server, player, s))?.contents).toEqual(FULL);
});

test('mode 2: number keys move other items between the hotbar and the box', async ({ player, server }) => {
    const s = await setup(server, player);
    // Hotbar 1 holds the emeralds: key 2 on box slot 5.
    await click(player, 5, 1, 2);
    expect((await finish(server, player, s))?.contents).toEqual([...FULL, '5:EMERALD:16']);
});

test('mode 2 with button 40: the off-hand swap cannot move the box', async ({ player, server }) => {
    const s = await setup(server, player);
    await offHandKey(player, BOX);
    expect((await finish(server, player, s))?.contents).toEqual(FULL);
});

test('mode 2 with button 40: a box open from the off hand cannot be swapped into the window', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    await server.execute(`item replace entity ${player.username} weapon.offhand from entity ${player.username} hotbar.0`);
    await server.execute(`item replace entity ${player.username} hotbar.0 with air`);
    await sleep(250);
    const before = await count(server, m);
    await openBox(player, true);

    // Into the box's own slots: vanilla refuses a shulker box there by itself, so this holds
    // even without the lock. The next test aims at inventory slots, which only the lock covers.
    await offHandKey(player, 5);
    await offHandKey(player, 0);
    if (player.bot.currentWindow) {
        player.bot.closeWindow(player.bot.currentWindow);
    }
    await sleep(500);

    expect(await count(server, m)).toBe(before);
    expect(await box(server, player, 40)).toEqual({ tagged: false, contents: FULL });
    await expectNoWarnings(server);
});

test('mode 3: middle-click clone in survival creates nothing', async ({ player, server }) => {
    const s = await setup(server, player);
    await click(player, 0, 2, 3);
    await click(player, 30, 0, 0);
    await click(player, BOX, 2, 3);
    await click(player, 31, 0, 0);
    expect((await finish(server, player, s))?.contents).toEqual(FULL);
});

test('mode 4: throwing the open box, one or the stack, is refused', async ({ player, server }) => {
    const s = await setup(server, player);
    await click(player, BOX, 0, 4);
    await click(player, BOX, 1, 4);
    expect((await finish(server, player, s))?.contents).toEqual(FULL);
});

test('mode 4: throwing from the box drops exactly what was thrown', async ({ player, server }) => {
    const s = await setup(server, player);
    await click(player, 0, 0, 4);
    await click(player, 1, 1, 4);
    expect((await finish(server, player, s))?.contents).toEqual(['0:DIAMOND:63', '2:DIAMOND:64']);
    await server.execute('kill @e[type=item]');
});

test('mode 0 outside the window: the cursor is thrown, an empty cursor throws nothing', async ({ player, server }) => {
    const s = await setup(server, player);
    await click(player, -999, 0, 0);
    await click(player, 0, 0, 0);
    await click(player, -999, 0, 0);
    expect((await finish(server, player, s))?.contents).toEqual(['1:DIAMOND:64', '2:DIAMOND:64']);
    await server.execute('kill @e[type=item]');
});

test('mode 5: dragging across box slots, and across the box itself, never moves the box', async ({ player, server }) => {
    const s = await setup(server, player);
    await click(player, EMERALDS, 0, 0);
    // Left drag over box slots 3, 4 and the box: start, add each slot, end.
    await click(player, -999, 0, 5);
    for (const slot of [3, 4, BOX]) {
        await click(player, slot, 1, 5);
    }
    await click(player, -999, 2, 5);
    // Whatever is left on the cursor goes back.
    await click(player, EMERALDS, 0, 0);
    const state = await finish(server, player, s);
    expect(state?.contents.slice(0, 3)).toEqual(FULL);
});

test('mode 6: double-click collecting gathers without making anything', async ({ player, server }) => {
    const s = await setup(server, player);
    // Half a stack onto the cursor, then collect the rest of the diamonds onto it.
    await click(player, 1, 1, 0);
    await click(player, 1, 0, 6);
    await click(player, 30, 0, 0);
    await finish(server, player, s);
});

test('a shulker box cannot be put inside the open box, by click or by shift', async ({ player, server }) => {
    const s = await setup(server, player);
    const inner = marker();
    await giveBox(server, player, inner, 1);
    // The second box lands in hotbar 2, window slot 56.
    await click(player, 56, 0, 0);
    await click(player, 5, 0, 0);
    await click(player, 56, 0, 0);
    await click(player, 56, 0, 1);
    expect((await finish(server, player, s))?.contents).toEqual(FULL);
    expect(await box(server, player, 2)).toEqual({ tagged: false, contents: ['0:DIAMOND:64'] });
    expect(await count(server, inner)).toBe(64);
});

test('a box still tagged by a session long gone moves freely while another box is open', async ({ player, server }) => {
    // Hotbar 2, window slot 56: an empty box whose tag outlived its session (see No residue).
    const s = await setup(server, player, async m => {
        await giveBox(server, player, m, 0);
        expect(await server.execute(`pst staletag ${player.username} 2`)).toContain('ok');
    });

    await click(player, 56, 0, 0);
    await click(player, 30, 0, 0);

    expect((await finish(server, player, s))?.contents).toEqual(FULL);
    expect(await box(server, player, 2)).toBeNull();
    expect(await box(server, player, 12)).toEqual({ tagged: true, contents: [] });
});

test('mode 2: a number key aimed at a main-inventory or hotbar slot cannot take the box out', async ({ player, server }) => {
    const s = await setup(server, player);
    // Key 1 (hotbar 0, the box) on an empty main-inventory slot, and on the emeralds' hotbar slot.
    await click(player, 27, 0, 2);
    await click(player, EMERALDS, 0, 2);
    expect((await finish(server, player, s))?.contents).toEqual(FULL);
});

test('mode 2 with button 40: a box open from the off hand cannot be swapped onto an inventory slot', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    await give(server, player, 'emerald', 16, m);
    await server.execute(`item replace entity ${player.username} weapon.offhand from entity ${player.username} hotbar.0`);
    await server.execute(`item replace entity ${player.username} hotbar.0 with air`);
    await sleep(250);
    const before = await count(server, m);
    await openBox(player, true);

    // An empty main-inventory slot, the empty hotbar slot, and the emeralds.
    await offHandKey(player, 27);
    await offHandKey(player, BOX);
    await offHandKey(player, EMERALDS);
    if (player.bot.currentWindow) {
        player.bot.closeWindow(player.bot.currentWindow);
    }
    await sleep(500);

    expect(await count(server, m)).toBe(before);
    expect(await box(server, player, 40)).toEqual({ tagged: false, contents: FULL });
    await expectNoWarnings(server);
});
