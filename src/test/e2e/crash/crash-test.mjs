// Crash and stop tests: the one tier plugwright cannot drive, because each case needs the server
// to die and start again inside the test. Run through `./gradlew crashTest`, which stages the
// plugins into plugwright's test server directory first and passes JAVA, the Java 25 launcher.
//
// Each case: start the server, join, open a box and move items, then end the server either with
// a crash (the companion's `pst halt`: no save, no shutdown hooks, no plugin disable) or with a
// real `stop`. Start it again, join as the same player, and check that every marked item exists
// exactly once and the box is whole, untagged, with no escrow left.

import { spawn } from 'node:child_process';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import mineflayer from 'mineflayer';
import { RconConnection } from '@plugwright/runner/dist/lib/rcon/connection.js';

const here = path.dirname(fileURLToPath(import.meta.url));
const RUN_DIR = path.resolve(here, '../generated/local/run');
const JAVA = process.env.JAVA ?? 'java';
const PORT = 25865;
const RCON_PORT = 25875;
const PLATFORM_Y = 200;
const MOVEMENT = new Set(['position', 'position_look', 'look', 'flying']);

const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));
let failures = 0;

function check(condition, message) {
    if (condition) {
        console.log(`    ok   ${message}`);
    } else {
        failures++;
        console.log(`    FAIL ${message}`);
    }
}

/** Starts the server and resolves once it is ready, with a function that waits for it to exit. */
async function startServer() {
    // The EULA agreement is the one build.gradle.kts records with acceptEula.set(true), passed the
    // way plugwright passes it.
    const server = spawn(JAVA, ['-Xmx2G', '-Dcom.mojang.eula.agree=true', '-jar', 'server.jar', '--nogui'],
        { cwd: RUN_DIR, stdio: ['pipe', 'pipe', 'pipe'] });
    const exited = new Promise(resolve => server.once('exit', resolve));
    let log = '';
    await new Promise((resolve, reject) => {
        const timeout = setTimeout(() => reject(new Error('server did not start in 180 s')), 180_000);
        server.stdout.on('data', chunk => {
            log += chunk;
            if (/Done \([\d.]+s\)!/.test(log)) {
                clearTimeout(timeout);
                resolve();
            }
        });
        server.once('exit', code => reject(new Error(`server exited with ${code} while starting`)));
    });
    server.stdout.on('data', chunk => {
        log += chunk;
    });
    const rcon = new RconConnection('localhost', RCON_PORT, 'plugwright');
    return { server, exited, rcon, log: () => log };
}

/** Joins as a 26.1 client, with the end-of-tick packet 26.3 insists on (see plugins/bots-26-1.ts). */
async function join(name) {
    const bot = mineflayer.createBot({ host: 'localhost', port: PORT, username: name, version: '26.1', auth: 'offline' });
    const client = bot._client;
    const write = client.write.bind(client);
    client.write = (packet, params) => {
        write(packet, params);
        if (MOVEMENT.has(packet)) {
            write('tick_end', {});
        }
    };
    bot.on('error', () => undefined);
    await new Promise((resolve, reject) => {
        bot.once('spawn', resolve);
        bot.once('kicked', reason => reject(new Error(`kicked: ${JSON.stringify(reason)}`)));
    });
    return bot;
}

async function ready(rcon, bot) {
    for (let i = 0; i < 100; i++) {
        if ((await rcon.execute(`pst ready ${bot.username}`)).includes('loaded=true')) {
            break;
        }
        await sleep(100);
    }
    await rcon.execute(`fill -8 ${PLATFORM_Y} -8 8 ${PLATFORM_Y} 8 minecraft:stone`);
    await rcon.execute(`tp ${bot.username} 0 ${PLATFORM_Y + 1} 0 0 0`);
    for (let i = 0; i < 50 && Math.abs(bot.entity.position.y - (PLATFORM_Y + 1)) > 0.01; i++) {
        await sleep(100);
    }
    await sleep(300);
}

async function openBox(bot) {
    bot.activateItem(false);
    bot.deactivateItem();
    for (let i = 0; i < 50; i++) {
        if (bot.currentWindow?.type === 'minecraft:shulker_box') {
            return bot.currentWindow;
        }
        await sleep(100);
    }
    throw new Error('the box did not open');
}

/** A stack from box slot `from` to main-inventory window slot `to`. */
async function takeStack(bot, from, to) {
    await bot.clickWindow(from, 0, 0);
    await bot.clickWindow(to, 0, 0);
    await sleep(200);
}

async function count(rcon, marker) {
    return Number(/count=(\d+)/.exec(await rcon.execute(`pst count ${marker}`))?.[1] ?? NaN);
}

async function boxState(rcon, name) {
    return (await rcon.execute(`pst box ${name} 0`)).trim();
}

async function crash(handle) {
    // The halt kills the server before it can answer.
    await handle.rcon.execute('pst halt', 2000).catch(() => undefined);
    await handle.exited;
}

async function stop(handle) {
    await handle.rcon.execute('stop', 2000).catch(() => undefined);
    await handle.exited;
}

/** One case: set up before the end, end the server, start again, check after. */
async function runCase(title, name, before, end, expectedBox, expectedCount) {
    console.log(`  ${title}`);
    const marker = `crash${Date.now().toString(36)}`;
    let handle = await startServer();
    const bot = await join(name);
    await ready(handle.rcon, bot);
    await handle.rcon.execute(`clear ${name}`);
    await handle.rcon.execute(`pst givebox ${name} ${marker} 3`);
    await sleep(300);
    await before(handle, bot);
    await end(handle);
    bot.end();

    handle = await startServer();
    try {
        const again = await join(name);
        await ready(handle.rcon, again);
        check(await count(handle.rcon, marker) === expectedCount, `${expectedCount} marked items exist, each once`);
        const state = await boxState(handle.rcon, name);
        check(state.includes(`tagged=false contents=[${expectedBox.join(',')}]`), `the box is whole and untagged: ${state}`);
        check((await handle.rcon.execute(`pst escrow ${name}`)).includes('escrow=false'), 'no escrow is left behind');
        check(!handle.log().includes('Failed to save player data'), 'player data saved without error');
        // A crash leaves the box open, so the join recovers it and says so. A real stop restores
        // it on the way down, so the join must find nothing to recover.
        const recovered = handle.log().includes('had a box open when the server last stopped');
        check(recovered === (end === crash), end === crash ? 'the join logged the recovery' : 'the join had nothing to recover');
        check(!handle.log().includes('No box tagged'), 'no contents were given back loose');
        again.end();
    } finally {
        await stop(handle);
    }
}

const TWO_LEFT = ['1:DIAMOND:64', '2:DIAMOND:64'];

await runCase('a crash after the last save: the box and the inventory come back as saved',
    'crashsaved',
    async (handle, bot) => {
        await openBox(bot);
        await takeStack(bot, 0, 27);
        await handle.rcon.execute('save-all flush');
        await sleep(500);
    },
    crash, TWO_LEFT, 192);

await runCase('a crash after moves that were never saved: everything rolls back together',
    'crashunsaved',
    async (handle, bot) => {
        await openBox(bot);
        await takeStack(bot, 0, 27);
        await handle.rcon.execute('save-all flush');
        await sleep(500);
        // Not saved: the crash comes first.
        await takeStack(bot, 1, 28);
    },
    crash, TWO_LEFT, 192);

await runCase('a crash with the box open since before the save: the escrow comes back',
    'crashopen',
    async (handle, bot) => {
        await openBox(bot);
        await sleep(200);
        await handle.rcon.execute('save-all flush');
        await sleep(500);
    },
    crash, ['0:DIAMOND:64', '1:DIAMOND:64', '2:DIAMOND:64'], 192);

await runCase('a real stop with the box open: restored before the save',
    'stopopen',
    async (handle, bot) => {
        await openBox(bot);
        await takeStack(bot, 0, 27);
    },
    stop, TWO_LEFT, 192);

console.log(failures === 0 ? '  all crash and stop cases passed' : `  ${failures} check(s) failed`);
process.exit(failures === 0 ? 0 : 1);
