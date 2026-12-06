import { test, expect, sleep, type PlayerWrapper, type ServerWrapper } from '@plugwright/runner';
import { box, clientOf, count, escrow, expectNoWarnings, give, giveBox, marker, openBox, ready } from './support/boxes.js';

/*
 * Races: packets landing around a death, a disconnect, a second login or a kick, and a window
 * that is never closed. IDs refer to the spec's research table. Every test checks conservation
 * and that no tagged box or escrow is left once the player is back.
 */

type CreatePlayer = (options?: { username?: string }) => Promise<PlayerWrapper>;

function rawClick(player: PlayerWrapper, windowId: number, slot: number, button = 0, mode = 0): void {
    clientOf(player).write('window_click', { windowId, stateId: -1, slot, mouseButton: button, mode, changedSlots: [], cursorItem: undefined });
}

async function gone(server: ServerWrapper, name: string): Promise<void> {
    const deadline = Date.now() + 15000;
    while ((await server.execute('list')).includes(name)) {
        if (Date.now() > deadline) {
            throw new Error(`${name} is still online`);
        }
        await sleep(200);
    }
}

async function rejoin(server: ServerWrapper, name: string, createPlayer: CreatePlayer): Promise<PlayerWrapper> {
    await gone(server, name);
    const again = await createPlayer({ username: name });
    await ready(server, again);
    return again;
}

/** Back after the race: nothing made or lost, the box home and untagged, no escrow. */
async function settled(server: ServerWrapper, player: PlayerWrapper, m: string, expected: number): Promise<void> {
    expect(await count(server, m)).toBe(expected);
    expect((await box(server, player, 0))?.tagged).toBe(false);
    expect(await escrow(server, player)).toBe(false);
    await expectNoWarnings(server);
}

async function clicksRacingDeath(server: ServerWrapper, player: PlayerWrapper, keepInventory: boolean): Promise<void> {
    const m = marker();
    await server.execute(`gamerule keep_inventory ${keepInventory}`);
    try {
        await giveBox(server, player, m, 3);
        const window = await openBox(player);
        let running = true;
        const spam = (async () => {
            for (let i = 0; running; i++) {
                rawClick(player, window.id, i % 3, 0, 1);
                await sleep(20);
            }
        })();
        await sleep(200);
        await server.execute(`kill ${player.username}`);
        await sleep(500);
        running = false;
        await spam;
        await sleep(1000);
        expect(await count(server, m)).toBe(192);
        expect(await escrow(server, player)).toBe(false);
    } finally {
        await server.execute('gamerule keep_inventory false');
        await server.execute('kill @e[type=item]');
    }
}

test('A6: shift-clicks every tick while the player dies, keepInventory off', async ({ player, server }) => {
    await clicksRacingDeath(server, player, false);
});

test('A6: shift-clicks every tick while the player dies, keepInventory on', async ({ player, server }) => {
    await clicksRacingDeath(server, player, true);
});

test('B1: a window never closed, through movement, pickups, damage, a save and a world change', async ({ player, server, createPlayer }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    const window = await openBox(player);
    rawClick(player, window.id, 0, 0, 1);
    await sleep(250);

    await server.execute(`tp ${player.username} 300 210 300`);
    await give(server, player, 'emerald', 16, m);
    await server.execute(`damage ${player.username} 4 minecraft:generic`);
    await server.execute('save-all');
    await server.execute(`execute in minecraft:the_nether run tp ${player.username} 0 120 0`);
    await sleep(1500);
    // The old window, still open on the server: one more click.
    rawClick(player, window.id, 1, 0, 1);
    await sleep(250);
    const before = await count(server, m);
    expect(before).toBe(192 + 16);

    const name = player.username;
    player.bot.quit();
    const again = await rejoin(server, name, createPlayer);
    await settled(server, again, m, before);
});

test('B2: clicks then an abrupt socket reset, in one write', async ({ player, server, createPlayer }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    const window = await openBox(player);
    const name = player.username;

    rawClick(player, window.id, 0, 0, 1);
    rawClick(player, window.id, 1, 0, 4);
    rawClick(player, window.id, 2, 1, 4);
    clientOf(player).socket.destroy();

    const again = await rejoin(server, name, createPlayer);
    await settled(server, again, m, 192);
    // A second quit and join finds nothing left behind either.
    again.bot.quit();
    const third = await rejoin(server, name, createPlayer);
    await settled(server, third, m, 192);
    await server.execute('kill @e[type=item]');
});

test('B3: the same account logging in again while the box is open', async ({ player, server, createPlayer }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    const window = await openBox(player);
    rawClick(player, window.id, 0, 0, 1);
    await sleep(250);
    const name = player.username;

    // No waiting for the first to leave: the server kicks it for the second.
    const second = await createPlayer({ username: name });
    await ready(server, second);

    await settled(server, second, m, 192);
});

test('B4: kicked by the server\'s own spam limit while the box is open', async ({ player, server, createPlayer }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    const window = await openBox(player);
    rawClick(player, window.id, 0, 0, 1);
    const name = player.username;

    // Paper limits tab-completion requests and kicks for spam from the network thread, a
    // different path from /kick.
    for (let i = 0; i < 1000; i++) {
        clientOf(player).write('tab_complete', { transactionId: i, text: '/' });
    }

    const again = await rejoin(server, name, createPlayer);
    await settled(server, again, m, 192);
});

test('B5: clicks, close, reopen, clicks, a throw and a disconnect, all in one write', async ({ player, server, createPlayer }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    const window = await openBox(player);
    const name = player.username;
    const client = clientOf(player);

    rawClick(player, window.id, 0, 0, 1);
    client.write('close_window', { windowId: window.id });
    client.write('use_item', { hand: 0, sequence: 1, rotation: { x: 0, y: 0 } });
    rawClick(player, window.id + 1, 1, 0, 1);
    rawClick(player, window.id + 1, 2, 1, 4);
    client.end();

    const again = await rejoin(server, name, createPlayer);
    await settled(server, again, m, 192);
    await server.execute('kill @e[type=item]');
});

test('C10: the races again on a server running at 2 ticks per second', async ({ player, server, createPlayer }) => {
    await server.execute('tick rate 2');
    try {
        await clicksRacingDeath(server, player, false);

        const m = marker();
        const fresh = await createPlayer();
        await giveBox(server, fresh, m, 3);
        const window = await openBox(fresh);
        const name = fresh.username;
        for (let i = 0; i < 20; i++) {
            rawClick(fresh, window.id, i % 3, 0, i % 2 === 0 ? 1 : 4);
        }
        clientOf(fresh).end();
        const again = await rejoin(server, name, createPlayer);
        await settled(server, again, m, 192);
    } finally {
        await server.execute('tick rate 20');
        await server.execute('kill @e[type=item]');
    }
});
