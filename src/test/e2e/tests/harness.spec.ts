import { test, expect, sleep } from '@plugwright/runner';
import { count, give, giveBox, marker } from './support/boxes.js';

test('the plugin, the companion and the translators load', { requires: { consoleOutput: 'full' } }, async ({ server }) => {
    const plugins = await server.execute('plugins');
    expect(plugins).toContain('PocketShulker');
    expect(plugins).toContain('PocketShulkerTest');
    expect(plugins).toContain('ViaVersion');
    expect(plugins).toContain('ViaBackwards');
});

test('a bot joins as a 26.1 client and stays connected', async ({ player, server }) => {
    expect(player.bot.version).toBe('26.1');
    // The server kicks a client whose movement it cannot accept, about a second in.
    await sleep(4000);
    expect(player.bot.entity).toBeDefined();
    expect(await count(server, marker())).toBe(0);
});

test('the oracle counts marked items in an inventory, inside a box, and on the ground', async ({ player, server }) => {
    const m = marker();
    await give(server, player, 'diamond', 10, m);
    expect(await count(server, m)).toBe(10);

    await giveBox(server, player, m, 2);
    expect(await count(server, m)).toBe(10 + 128);

    const loose = player.bot.inventory.items().find(item => item.name === 'diamond');
    expect(loose).toBeDefined();
    await player.bot.tossStack(loose!);
    await sleep(500);
    expect(await count(server, m)).toBe(10 + 128);

    await server.execute('kill @e[type=item]');
    await sleep(250);
    expect(await count(server, m)).toBe(128);
});
