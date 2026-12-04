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

/** Whether the player has escrowed contents in their data. */
export async function escrow(server: ServerWrapper, player: PlayerWrapper): Promise<boolean> {
    return (await server.execute(`pst escrow ${player.username}`)).includes('escrow=true');
}

/**
 * Puts a box in the player's first free slot, holding `stacks` stacks of 64 marked diamonds from
 * slot 0 on. Waits for the player to be loaded first, so the box can be used right away.
 */
export async function giveBox(server: ServerWrapper, player: PlayerWrapper, m: string, stacks: number, name?: string): Promise<void> {
    await ready(server, player);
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
