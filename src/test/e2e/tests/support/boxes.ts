import { expect, sleep, waitUntil, type PlayerWrapper, type ServerWrapper } from '@plugwright/runner';

/**
 * What the specs share. Every item a test cares about carries a marker of its own, so the
 * companion plugin can count exactly that test's items wherever they are. The rule for every
 * dupe test: the count before an action equals the count after it.
 */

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

/** Whether the player has escrowed contents in their data. */
export async function escrow(server: ServerWrapper, player: PlayerWrapper): Promise<boolean> {
    return (await server.execute(`pst escrow ${player.username}`)).includes('escrow=true');
}

/** Puts a box in the player's first free slot, holding `stacks` stacks of 64 marked diamonds from slot 0 on. */
export async function giveBox(server: ServerWrapper, player: PlayerWrapper, m: string, stacks: number, name?: string): Promise<void> {
    await server.execute(`pst givebox ${player.username} ${m} ${stacks}${name ? ' ' + name : ''}`);
    await sleep(250);
}

/** Gives the player marked items. */
export async function give(server: ServerWrapper, player: PlayerWrapper, material: string, amount: number, m: string): Promise<void> {
    await server.execute(`pst give ${player.username} ${material} ${amount} ${m}`);
    await sleep(250);
}

/** Right-clicks the air with the item in hand and waits for the box's window. */
export async function openBox(player: PlayerWrapper, offHand = false): Promise<any> {
    player.bot.activateItem(offHand);
    player.bot.deactivateItem();
    await waitUntil(() => player.bot.currentWindow?.type === 'minecraft:shulker_box', { timeout: 5000 });
    return player.bot.currentWindow;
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
