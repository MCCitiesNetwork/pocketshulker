import { test, expect, sleep, type PlayerWrapper, type ServerWrapper } from '@plugwright/runner';

import { FULL, box, clientOf, conserved, count, escrow, expectNoWarnings, giveBox, marker, openBox, rejoin, warnings } from './support/boxes.js';

/*
 * Every way a session ends. Each test: a box with 3 marked stacks in slot 0; open it; move one
 * stack out into the first main-inventory slot (Bukkit slot 9); then end the session somehow.
 * Afterwards the marked total is unchanged, the box holds the two stacks that were left, and it
 * is untagged with no escrow behind it.
 */

const LEFT_IN_BOX = ['1:DIAMOND:64', '2:DIAMOND:64'];

async function openAndTakeOne(server: ServerWrapper, player: PlayerWrapper, m: string): Promise<any> {
    await giveBox(server, player, m, 3);
    const window = await openBox(player);
    await player.bot.clickWindow(0, 0, 0);
    await player.bot.clickWindow(27, 0, 0);
    await sleep(250);
    return window;
}

async function expectRestored(server: ServerWrapper, player: PlayerWrapper, slot = 0): Promise<void> {
    expect(await box(server, player, slot)).toEqual({ tagged: false, contents: LEFT_IN_BOX });
    expect(await escrow(server, player)).toBe(false);
    await expectNoWarnings(server);
}

test('closing the window restores the box', async ({ player, server }) => {
    const m = marker();
    const window = await openAndTakeOne(server, player, m);

    player.bot.closeWindow(window);
    await sleep(500);

    await expectRestored(server, player);
    expect(await count(server, m)).toBe(192);
});

test('quitting restores the box, and it is saved restored', async ({ player, server, createPlayer }) => {
    const m = marker();
    await openAndTakeOne(server, player, m);

    player.bot.quit();
    const again = await rejoin(server, player, createPlayer);

    await expectRestored(server, again);
    expect(await count(server, m)).toBe(192);
});

test('quitting in the same moment as a click loses and duplicates nothing', async ({ player, server, createPlayer }) => {
    const m = marker();
    await openAndTakeOne(server, player, m);

    // Move a second stack out, and drop the connection without waiting for the server's answer.
    void player.bot.clickWindow(1, 0, 0).catch(() => undefined);
    void player.bot.clickWindow(28, 0, 0).catch(() => undefined);
    clientOf(player).end();
    const again = await rejoin(server, player, createPlayer);

    expect(await count(server, m)).toBe(192);
    const state = await box(server, again, 0);
    expect(state?.tagged).toBe(false);
    expect(await escrow(server, again)).toBe(false);
});

test('being kicked restores the box', async ({ player, server, createPlayer }) => {
    const m = marker();
    await openAndTakeOne(server, player, m);

    await server.execute(`kick ${player.username} test`);
    const again = await rejoin(server, player, createPlayer);

    await expectRestored(server, again);
    expect(await count(server, m)).toBe(192);
});

test('dying drops the box with its contents inside, and nothing extra', async ({ player, server }) => {
    const m = marker();
    await server.execute('gamerule keep_inventory false');
    await openAndTakeOne(server, player, m);

    await server.execute(`kill ${player.username}`);
    await sleep(1000);

    expect(await count(server, m)).toBe(192);
    const ground = await server.execute('pst groundboxes');
    expect(ground).toContain('boxes=1 ');
    expect(ground).toContain(`tagged=false contents=[${LEFT_IN_BOX.join(',')}]`);
    expect(await escrow(server, player)).toBe(false);
    await server.execute('kill @e[type=item]');
});

test('dying under keepInventory keeps the box with its contents inside', async ({ player, server }) => {
    const m = marker();
    await server.execute('gamerule keep_inventory true');
    try {
        await openAndTakeOne(server, player, m);

        await server.execute(`kill ${player.username}`);
        await sleep(1500);

        expect(await count(server, m)).toBe(192);
        await expectRestored(server, player);
    } finally {
        await server.execute('gamerule keep_inventory false');
    }
});

test('another inventory forced open over the box restores it', async ({ player, server }) => {
    const m = marker();
    await openAndTakeOne(server, player, m);

    await server.execute(`pst openchest ${player.username}`);
    await sleep(500);

    expect(JSON.stringify(player.bot.currentWindow?.title)).toContain('pst chest');
    await expectRestored(server, player);
    expect(await count(server, m)).toBe(192);
});

test('changing world with the box open loses and duplicates nothing', async ({ player, server }) => {
    const m = marker();
    await openAndTakeOne(server, player, m);

    await server.execute(`execute in minecraft:the_end run tp ${player.username} 100 80 0`);
    await sleep(1500);
    if (player.bot.currentWindow) {
        player.bot.closeWindow(player.bot.currentWindow);
        await sleep(500);
    }

    expect(await count(server, m)).toBe(192);
    await expectRestored(server, player);
});

test('changing gamemode with the box open loses and duplicates nothing', async ({ player, server }) => {
    const m = marker();
    const window = await openAndTakeOne(server, player, m);

    await server.execute(`gamemode adventure ${player.username}`);
    await server.execute(`gamemode survival ${player.username}`);
    await sleep(500);
    if (player.bot.currentWindow) {
        player.bot.closeWindow(player.bot.currentWindow ?? window);
        await sleep(500);
    }

    expect(await count(server, m)).toBe(192);
    await expectRestored(server, player);
});

test('a box left open by a crash is put back when the player joins', async ({ player, server, createPlayer }) => {
    const m = marker();
    await giveBox(server, player, m, 0);
    expect(await server.execute(`pst plantescrow ${player.username} ${m} 2`)).toContain('ok');
    expect(await box(server, player, 0)).toEqual({ tagged: true, contents: [] });

    player.bot.quit();
    const again = await rejoin(server, player, createPlayer);

    expect(await box(server, again, 0)).toEqual({ tagged: false, contents: ['0:DIAMOND:64', '1:DIAMOND:64'] });
    expect(await escrow(server, again)).toBe(false);
    expect(await count(server, m)).toBe(128);
    expect(await warnings(server)).toContain('had a box open when the server last stopped');
});

test('an unreadable escrow is given back as far as it can be read, and does not stop boxes opening', async ({ player, server, createPlayer }) => {
    const m = marker();
    await giveBox(server, player, m, 3);
    // A session id that is not one, an unreadable slot, and one readable stack of 64.
    expect(await server.execute(`pst corruptescrow ${player.username} ${m}`)).toContain('ok');

    player.bot.quit();
    const again = await rejoin(server, player, createPlayer);

    expect(await escrow(server, again)).toBe(false);
    expect(await count(server, m)).toBe(192 + 64);
    await conserved(server, m, async () => again.bot.closeWindow(await openBox(again)));
    expect(await box(server, again, 0)).toEqual({ tagged: false, contents: FULL });
    const logged = await warnings(server);
    expect(logged).toContain('no readable session id');
    expect(logged).toContain('slot 0 could not be read');
});

test('disabling the plugin with a box open restores it', async ({ player, server }) => {
    const m = marker();
    await openAndTakeOne(server, player, m);

    try {
        await server.execute('pst disable');
        await sleep(500);

        expect(player.bot.currentWindow?.type).not.toBe('minecraft:shulker_box');
        await expectRestored(server, player);
        expect(await count(server, m)).toBe(192);
    } finally {
        await server.execute('pst enable');
    }

    await openBox(player);
});

for (const mode of ['spectator', 'creative']) {
    test(`switching to ${mode} with the box open loses and duplicates nothing`, async ({ player, server }) => {
        const m = marker();
        await openAndTakeOne(server, player, m);

        try {
            await server.execute(`gamemode ${mode} ${player.username}`);
            await sleep(500);
            if (player.bot.currentWindow) {
                player.bot.closeWindow(player.bot.currentWindow);
                await sleep(500);
            }
        } finally {
            await server.execute(`gamemode survival ${player.username}`);
        }
        await sleep(250);

        expect(await count(server, m)).toBe(192);
        await expectRestored(server, player);
    });
}

test('a box left open by a crash is put back when the plugin is enabled with the player online', async ({ player, server }) => {
    const m = marker();
    await giveBox(server, player, m, 0);
    expect(await server.execute(`pst plantescrow ${player.username} ${m} 2`)).toContain('ok');

    try {
        await server.execute('pst disable');
    } finally {
        await server.execute('pst enable');
    }
    await sleep(500);

    expect(await box(server, player, 0)).toEqual({ tagged: false, contents: ['0:DIAMOND:64', '1:DIAMOND:64'] });
    expect(await escrow(server, player)).toBe(false);
    expect(await count(server, m)).toBe(128);
    expect(await warnings(server)).toContain('had a box open when the server last stopped');
});
