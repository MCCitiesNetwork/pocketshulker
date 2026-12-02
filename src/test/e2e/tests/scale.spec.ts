import { test, expect, sleep, type PlayerWrapper, type ServerWrapper } from '@plugwright/runner';
import { PLATFORM_Y, clientOf, marker, openBox, ready } from './support/boxes.js';

/*
 * Cost. The worst ordinary contents a box can hold are 27 writable books at vanilla's limit of
 * 100 pages of 1024 characters: about 2.7 MB. Holding such boxes open must not slow the server,
 * and neither must a modified client clicking every tick to force work. Budgets are relative to
 * the same server with the boxes closed, so they mean the same on a slow CI machine.
 */

const BUDGET_MS = 10;

/** Players in the busy-server comparison. */
const BUSY_PLAYERS = 150;

/** The server's average tick time over the last 5 seconds, from Paper's /mspt. */
async function mspt(server: ServerWrapper): Promise<number> {
    await sleep(6000);
    const reply = (await server.execute('mspt')).replace(/§./g, '');
    const found = /:\s*\S*\s*([\d.]+)\//.exec(reply);
    if (!found) {
        throw new Error(`mspt answered: ${reply}`);
    }
    return Number(found[1]);
}

async function playersWithBookBoxes(server: ServerWrapper, first: PlayerWrapper,
                                    createPlayer: () => Promise<PlayerWrapper>, total: number): Promise<PlayerWrapper[]> {
    const players = [first];
    while (players.length < total) {
        players.push(await createPlayer());
    }
    for (const p of players) {
        await ready(server, p);
        await server.execute(`pst givebooks ${p.username} ${marker()}`);
    }
    return players;
}

/**
 * BUSY_PLAYERS players, each in a spot of their own with a box in hand and an identical box placed in
 * front of them, all doing the same thing over and over: open, move two stacks out and back,
 * close. Far busier than real players, who mostly leave their boxes shut.
 */
async function busyPlayers(server: ServerWrapper, first: PlayerWrapper,
                           createPlayer: () => Promise<PlayerWrapper>): Promise<PlayerWrapper[]> {
    const players = [first];
    while (players.length < BUSY_PLAYERS) {
        players.push(await createPlayer());
    }
    await server.execute('forceload add -32 -32 32 32');
    await server.execute(`fill -28 ${PLATFORM_Y} -26 28 ${PLATFORM_Y} 26 minecraft:stone`);
    const items = Array.from({ length: 27 }, (_, slot) => `{Slot:${slot}b,id:"minecraft:diamond",count:64}`).join(',');
    for (const [i, p] of players.entries()) {
        await ready(server, p);
        await server.execute(`pst givebox ${p.username} ${marker()} 27`);
        const x = -24 + 2 * (i % 25);
        const z = -24 + 4 * Math.floor(i / 25);
        await server.execute(`setblock ${x} ${PLATFORM_Y + 1} ${z + 1} minecraft:shulker_box{Items:[${items}]}`);
        // Facing south (yaw 0), at the placed box one block ahead.
        await server.execute(`tp ${p.username} ${x + 0.5} ${PLATFORM_Y + 1} ${z + 0.5} 0 0`);
    }
    await sleep(2000);
    return players;
}

/** Runs the same open, move, close loop for every player while measuring the tick time. */
async function loopWhileMeasuring(server: ServerWrapper, players: PlayerWrapper[],
                                  open: (p: PlayerWrapper) => Promise<any>): Promise<number> {
    let running = true;
    const loops = players.map((p, n) => (async () => {
        await sleep(n * 40);
        while (running) {
            try {
                const window = await open(p);
                await p.bot.clickWindow(0, 0, 0);
                await p.bot.clickWindow(30, 0, 0);
                await p.bot.clickWindow(30, 0, 0);
                await p.bot.clickWindow(0, 0, 0);
                p.bot.closeWindow(window);
            } catch {
                // A click the server answered late; the next round carries on.
            }
            await sleep(600);
        }
    })());
    const measured = await mspt(server);
    running = false;
    await Promise.all(loops);
    await sleep(1000);
    return measured;
}

test('ten boxes of full books held open cost the server next to nothing', async ({ player, server, createPlayer }) => {
    const players = await playersWithBookBoxes(server, player, createPlayer, 10);
    const closed = await mspt(server);

    for (const p of players) {
        await openBox(p);
    }
    const open = await mspt(server);

    console.log(`ten book boxes: ${closed} ms closed, ${open} ms open`);
    expect(open).toBeLessThan(closed + BUDGET_MS);
});

test('clients opening and closing a box of full books as fast as they can cannot lag the server', async ({ player, server, createPlayer }) => {
    const players = await playersWithBookBoxes(server, player, createPlayer, 3);
    const closed = await mspt(server);

    let running = true;
    const spam = players.map(p => (async () => {
        for (let i = 0; running; i++) {
            const client = clientOf(p);
            client.write('use_item', { hand: 0, sequence: i, rotation: { x: 0, y: 0 } });
            await sleep(50);
            if (p.bot.currentWindow) {
                client.write('close_window', { windowId: p.bot.currentWindow.id });
            }
            await sleep(50);
        }
    })());
    const spamming = await mspt(server);
    running = false;
    await Promise.all(spam);

    console.log(`three open-close clients: ${closed} ms closed, ${spamming} ms spamming`);
    expect(spamming).toBeLessThan(closed + BUDGET_MS);
});

test('a client clicking every tick in a box of full books cannot lag the server', async ({ player, server, createPlayer }) => {
    const players = await playersWithBookBoxes(server, player, createPlayer, 3);
    const closed = await mspt(server);

    const windows: any[] = [];
    for (const p of players) {
        windows.push(await openBox(p));
    }
    let running = true;
    const spam = players.map((p, n) => (async () => {
        for (let i = 0; running; i++) {
            // A book back and forth between two box slots: a real change every click.
            clientOf(p).write('window_click', {
                windowId: windows[n].id, stateId: -1, slot: i % 2 === 0 ? 0 : 1,
                mouseButton: 0, mode: 0, changedSlots: [], cursorItem: undefined,
            });
            await sleep(50);
        }
    })());
    const clicking = await mspt(server);
    running = false;
    await Promise.all(spam);

    console.log(`three clicking clients: ${closed} ms closed, ${clicking} ms clicking`);
    expect(clicking).toBeLessThan(closed + BUDGET_MS);
});

// Last: a hundred and fifty players leaving keep the server busy for a while afterwards.
test('a server full of busy players costs no more with portable boxes than with placed ones', async ({ player, server, createPlayer }) => {
    const players = await busyPlayers(server, player, createPlayer);
    const idle = await mspt(server);

    const placed = await loopWhileMeasuring(server, players, async p => {
        const block = p.bot.blockAt(p.bot.entity.position.offset(0, 0, 1));
        return p.bot.openBlock(block!);
    });

    // Looking straight up, at nothing: a right-click on the air opens the box in hand.
    for (const p of players) {
        await p.bot.look(0, Math.PI / 2, true);
    }
    const portable = await loopWhileMeasuring(server, players, p => openBox(p));

    console.log(`${players.length} busy players: ${idle} ms idle, ${placed} ms with placed boxes, ${portable} ms with portable boxes`);
    expect(portable).toBeLessThan(placed + 1);
    await server.execute(`fill -28 ${PLATFORM_Y + 1} -26 28 ${PLATFORM_Y + 1} 26 minecraft:air`);
});
