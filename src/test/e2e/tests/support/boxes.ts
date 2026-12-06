import { expect, sleep, waitUntil, type PlayerWrapper, type ServerWrapper } from '@plugwright/runner';

/**
 * What the specs share. Every item a test cares about carries a marker of its own, so the
 * companion plugin can count exactly that test's items wherever they are. The rule for every
 * dupe test: the count before an action equals the count after it.
 */

/** What `giveBox` puts in a box of three stacks, as `box` reports it. */
export const FULL = ['0:DIAMOND:64', '1:DIAMOND:64', '2:DIAMOND:64'];

let markers = 0;

/** A marker no other test in this run uses. */
export function marker(): string {
    return `m${Date.now().toString(36)}${(markers++).toString(36)}`;
}

/** How many items carry the marker, anywhere on the server. */
export async function count(server: ServerWrapper, m: string): Promise<number> {
    const reply = await server.execute(`pst count ${m}`);
    const found = /count=(\d+)/.exec(reply);
    if (!found) {
        throw new Error(`pst count ${m} answered: ${reply}`);
    }
    return Number(found[1]);
}

export interface BoxState {
    tagged: boolean;
    contents: string[];
}

/** The item in a Bukkit inventory slot, as the server sees it: whether it is tagged, and what is in it. */
export async function box(server: ServerWrapper, player: PlayerWrapper, slot: number): Promise<BoxState | null> {
    const reply = await server.execute(`pst box ${player.username} ${slot}`);
    const found = /tagged=(true|false) contents=\[(.*)\]/.exec(reply);
    if (!found) {
        return null;
    }
    return { tagged: found[1] === 'true', contents: found[2] === '' ? [] : found[2].split(',') };
}

/**
 * A fingerprint of the whole item in a Bukkit inventory slot, every component included: equal
 * only for equal items. The companion hashes the item's JSON with keys sorted, because
 * components are an unordered map and RCON cuts replies off near 4 KB.
 */
export async function itemJson(server: ServerWrapper, player: PlayerWrapper, slot: number): Promise<string> {
    const reply = await server.execute(`pst item ${player.username} ${slot}`);
    if (!reply.startsWith('item=')) {
        throw new Error(`pst item answered: ${reply}`);
    }
    return reply.slice('item='.length);
}

/** An item as one side sees it: its type, its stack size, whether it carries a session tag, and what it holds. */
export interface SlotView {
    type: string;
    count: number;
    tagged: boolean;
    contents: string[];
}

/** The item in a Bukkit inventory slot as the server has it, or null for an empty slot. */
export async function serverSlot(server: ServerWrapper, player: PlayerWrapper, slot: number): Promise<SlotView | null> {
    const reply = await server.execute(`pst box ${player.username} ${slot}`);
    const found = /type=(\S+) count=(\d+) tagged=(true|false) contents=\[(.*)\]/.exec(reply);
    if (!found) {
        return null;
    }
    return { type: found[1], count: Number(found[2]), tagged: found[3] === 'true', contents: found[4] === '' ? [] : found[4].split(',') };
}

/** The bot's own window slot for a Bukkit player-inventory slot: hotbar 36-44, main 9-35, armour 8-5, off hand 45. */
export function windowSlotOf(bukkitSlot: number): number {
    if (bukkitSlot < 9) {
        return 36 + bukkitSlot;
    }
    if (bukkitSlot < 36) {
        return bukkitSlot;
    }
    return bukkitSlot === 40 ? 45 : 44 - bukkitSlot;
}

/**
 * Where the client keeps a Bukkit inventory slot. With a container window open, the main
 * inventory and hotbar are part of that window, and the bot applies the server's updates to them
 * there, copying them into its own inventory only when the window closes. Armour and the off hand
 * are not in a container window, so they stay in the bot's inventory.
 */
function clientItem(player: PlayerWrapper, bukkitSlot: number): any {
    const window: any = player.bot.currentWindow;
    if (window && window !== player.bot.inventory && bukkitSlot < 36) {
        return window.slots[window.inventoryStart + (bukkitSlot < 9 ? 27 + bukkitSlot : bukkitSlot - 9)];
    }
    return player.bot.inventory.slots[windowSlotOf(bukkitSlot)];
}

/**
 * The item in a Bukkit inventory slot as the client was last told it is: what a player would
 * see. Read from the bot's own copy, which only packets from the server change.
 */
export function clientSlot(player: PlayerWrapper, bukkitSlot: number): SlotView | null {
    const item: any = clientItem(player, bukkitSlot);
    if (!item) {
        return null;
    }
    const data = item.componentMap?.get('custom_data')?.data?.value?.PublicBukkitValues?.value ?? {};
    const contents: string[] = [];
    const inside: any[] = item.componentMap?.get('container')?.data?.contents ?? [];
    inside.forEach((entry, i) => {
        if (entry && entry.itemCount > 0) {
            contents.push(`${i}:${player.bot.registry.items[entry.itemId].name.toUpperCase()}:${entry.itemCount}`);
        }
    });
    return { type: item.name.toUpperCase(), count: item.count, tagged: 'pocketshulker:session' in data, contents };
}

/**
 * Waits for the client's view of each slot to settle, then checks it is what the server has. A
 * client showing anything else is showing an item that is not there, or hiding one that is.
 */
export async function expectClientMatchesServer(server: ServerWrapper, player: PlayerWrapper, ...slots: number[]): Promise<void> {
    await sleep(500);
    for (const slot of slots) {
        expect({ slot, view: clientSlot(player, slot) }).toEqual({ slot, view: await serverSlot(server, player, slot) });
    }
}

/** Whether the player has escrowed contents in their data. */
export async function escrow(server: ServerWrapper, player: PlayerWrapper): Promise<boolean> {
    return (await server.execute(`pst escrow ${player.username}`)).includes('escrow=true');
}

/**
 * What PocketShulker has logged at WARNING or above since this was last called, which it then
 * forgets. It warns only when it falls back: contents given back loose, or a box left open by a
 * crash. So an ending that should be ordinary must leave nothing here, and a test that only
 * counts items still learns whether the contents went back into the box.
 */
export async function warnings(server: ServerWrapper): Promise<string> {
    return (await server.execute('pst warnings')).trim();
}

export async function expectNoWarnings(server: ServerWrapper): Promise<void> {
    expect(await warnings(server)).toBe('warnings=0');
}

/**
 * Puts a box in the player's first free slot, holding `stacks` stacks of 64 marked diamonds from
 * slot 0 on. Waits for the player to be loaded first, so the box can be used right away. Every
 * test starts here, so it also forgets any warnings logged before the test.
 */
export async function giveBox(server: ServerWrapper, player: PlayerWrapper, m: string, stacks: number, name?: string): Promise<void> {
    await ready(server, player);
    await warnings(server);
    await server.execute(`pst givebox ${player.username} ${m} ${stacks}${name ? ' ' + name : ''}`);
    await sleep(250);
}

/** Gives the player marked items. */
export async function give(server: ServerWrapper, player: PlayerWrapper, material: string, amount: number, m: string): Promise<void> {
    await server.execute(`pst give ${player.username} ${material} ${amount} ${m}`);
    await sleep(250);
}

/**
 * Waits until the server treats the bot as loaded. Since 1.21.4 the server ignores item use from
 * a client that has not said it finished loading the world (or timed out doing so), so a
 * right-click sent too early does nothing, and a test of "this box does not open" would pass
 * for the wrong reason.
 */
export async function ready(server: ServerWrapper, player: PlayerWrapper): Promise<void> {
    const deadline = Date.now() + 10000;
    while (!(await server.execute(`pst ready ${player.username}`)).includes('loaded=true')) {
        if (Date.now() > deadline) {
            throw new Error(`the server never saw ${player.username} finish loading`);
        }
        await sleep(100);
    }
    await onPlatform(server, player);
}

/** The height of the stone platform every test stands on, far above any terrain. */
export const PLATFORM_Y = 200;
let platformBuilt = false;

/**
 * Stands the player on the platform, looking level at open sky. A right-click only counts as on
 * the air when nothing is within reach in front of the player; on natural terrain that depends
 * on where a bot happened to spawn.
 */
export async function onPlatform(server: ServerWrapper, player: PlayerWrapper): Promise<void> {
    if (!platformBuilt) {
        await server.execute('forceload add -16 -16 16 16');
        await server.execute(`fill -8 ${PLATFORM_Y} -8 8 ${PLATFORM_Y} 8 minecraft:stone`);
        platformBuilt = true;
    }
    // Yaw 0, pitch 0: level, facing south, toward the platform's open edge eight blocks away.
    await server.execute(`tp ${player.username} 0 ${PLATFORM_Y + 1} 0 0 0`);
    // Until the client has the platform's chunk, it sees no block under its feet; a test that
    // reads or clicks the platform would fail depending on which test ran before it.
    await waitUntil(() => Math.abs(player.bot.entity.position.y - (PLATFORM_Y + 1)) < 0.01
            && player.bot.blockAt(player.bot.entity.position.offset(1, -1, 0))?.name === 'stone',
        { timeout: 5000 });
    await sleep(100);
}

/**
 * Right-clicks the air with the item in hand until the box's window opens. Repeated because a
 * player can open a box at most once every half second; a test that reopens sooner waits out
 * the rest. Tests of refusal use {@link opensOnUse}, which clicks once.
 */
export async function openBox(player: PlayerWrapper, offHand = false): Promise<any> {
    const deadline = Date.now() + 5000;
    while (player.bot.currentWindow?.type !== 'minecraft:shulker_box') {
        if (Date.now() > deadline) {
            throw new Error(`${player.username}'s box did not open`);
        }
        player.bot.activateItem(offHand);
        player.bot.deactivateItem();
        await waitUntil(() => player.bot.currentWindow?.type === 'minecraft:shulker_box', { timeout: 250 }).catch(() => undefined);
    }
    return player.bot.currentWindow;
}

/** Right-clicks the air with the item in hand, waits a second, and says whether a box window opened. */
export async function opensOnUse(player: PlayerWrapper): Promise<boolean> {
    return opensOnUseWithin(player, 1000);
}

/** Right-clicks the air with the item in hand, waits `ms`, and says whether a box window opened. */
export async function opensOnUseWithin(player: PlayerWrapper, ms: number): Promise<boolean> {
    player.bot.activateItem(false);
    player.bot.deactivateItem();
    await sleep(ms);
    return player.bot.currentWindow?.type === 'minecraft:shulker_box';
}

/** The connection underneath a bot, for packets a normal client would never send. */
export function clientOf(player: PlayerWrapper): any {
    return (player.bot as any)._client;
}

/** Runs the action and checks that no marked item appeared or disappeared. */
export async function conserved(server: ServerWrapper, m: string, action: () => Promise<void>): Promise<void> {
    const before = await count(server, m);
    await action();
    await sleep(500);
    expect(await count(server, m)).toBe(before);
}

/**
 * Removes the entities a test summoned (tagged "pst") and every item on the ground. Killing a
 * chested donkey or an armour stand drops items, and the next test's player, standing on the
 * same platform, would pick them up into the slot its box was meant to land in.
 */
export async function removeTestEntities(server: ServerWrapper): Promise<void> {
    await server.execute('kill @e[tag=pst]');
    await server.execute('kill @e[type=item]');
}

/** How a spec asks plugwright for another player, or the same one again. */
export type CreatePlayer = (options?: { username?: string }) => Promise<PlayerWrapper>;

/** Waits until the server no longer has the player online. */
export async function gone(server: ServerWrapper, player: PlayerWrapper): Promise<void> {
    const deadline = Date.now() + 10000;
    while ((await server.execute('list')).includes(player.username)) {
        if (Date.now() > deadline) {
            throw new Error(`${player.username} is still online`);
        }
        await sleep(200);
    }
}

/** The same player, joining again. */
export async function rejoin(server: ServerWrapper, player: PlayerWrapper, createPlayer: CreatePlayer): Promise<PlayerWrapper> {
    await gone(server, player);
    const again = await createPlayer({ username: player.username });
    await ready(server, again);
    return again;
}
