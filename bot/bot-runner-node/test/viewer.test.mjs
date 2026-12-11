import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { mkdtemp, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { pathToFileURL } from 'node:url';
import vm from 'node:vm';

import minecraftData from 'minecraft-data';
import mineflayer from 'mineflayer';
import { Vec3 } from 'vec3';

import { BotRegistry } from '../src/bots.mjs';
import {
  resolveViewerVersion,
  stopAllViews,
  stopView,
  view,
  viewerPackageSpecifier,
} from '../src/viewer.mjs';

function fakeViewerBot(window = null) {
  const bot = new EventEmitter();
  bot._client = new EventEmitter();
  bot._client.socket = { writable: true };
  bot.entity = { position: new Vec3(0.5, 64, 0.5), effects: {} };
  bot.registry = minecraftData('1.21.8');
  bot.currentWindow = window;
  bot.blockAt = () => ({ name: 'stone' });
  bot.loadPlugin = () => {};
  bot.pathfinder = { setMovements() {} };
  bot.quit = () => {};
  bot.end = () => {};
  return bot;
}

test('viewer defaults to the declared sibling sidecar', () => {
  assert.match(
    viewerPackageSpecifier(undefined, 'C:/repo/bot/bot-runner-node/runner.mjs'),
    /bot-runner-viewer\/node_modules\/prismarine-viewer\/index\.js$/,
  );
});

test('viewer maps a newer patch to its latest supported major version', () => {
  assert.equal(
    resolveViewerVersion('1.21.8', ['1.20.1', '1.21.1', '1.21.4']),
    '1.21.4',
  );
});

test('viewer rejects a missing version before opening a broken browser page', () => {
  assert.throws(
    () => resolveViewerVersion(null, ['1.21.4']),
    /did not provide a Minecraft version/,
  );
});

test('viewer rejects an unsupported major version with the supported list', () => {
  assert.throws(
    () => resolveViewerVersion('1.22.0', ['1.21.4']),
    /does not support Minecraft 1\.22\.0; supported versions: 1\.21\.4/,
  );
});

test('view reuses matching requests but replaces the server when what or mode changes', async () => {
  const dir = await mkdtemp(join(tmpdir(), 'vitaminmcp-viewer-stub-'));
  const stubFile = join(dir, 'stub-viewer.mjs');
  await writeFile(
    stubFile,
    `import { createServer } from 'node:http';
export const supportedVersions = ['1.21.4'];
export function mineflayer(bot, options) {
  const server = createServer((_req, res) => {
    res.writeHead(200, { 'content-type': 'application/json' });
    res.end(JSON.stringify({ kind: 'world', firstPerson: options.firstPerson, version: bot.version }));
  });
  server.listen(options.port, () => console.log('viewer stub listening'));
  bot.viewer = { close: () => { server.closeAllConnections?.(); server.close(); } };
}
`,
  );

  const previousPath = process.env.VITAMINMCP_VIEWER_PATH;
  process.env.VITAMINMCP_VIEWER_PATH = pathToFileURL(stubFile).href;
  const bot = fakeViewerBot();

  try {
    const invUrl = await view(bot, 'Tester1', 'inventory', 'third_person', '1.21.8');
    assert.equal(await view(bot, 'Tester1', 'inventory', 'third_person', '1.21.8'), invUrl);
    const invHtml = await (await fetch(invUrl)).text();
    assert.match(invHtml, /VitaminMCP inventory/);

    await assert.rejects(
      () => view(bot, 'Tester1', 'bogus', 'third_person', '1.21.8'),
      /Unknown view 'bogus'/,
    );

    const thirdUrl = await view(bot, 'Tester1', 'world', 'third_person', '1.21.8');
    assert.notEqual(thirdUrl, invUrl);
    await assert.rejects(fetch(invUrl));
    assert.deepEqual(await (await fetch(thirdUrl)).json(), {
      kind: 'world',
      firstPerson: false,
      version: '1.21.4',
    });
    assert.equal(await view(bot, 'Tester1', 'world', 'third_person', '1.21.8'), thirdUrl);

    const firstUrl = await view(bot, 'Tester1', 'world', 'first_person', '1.21.8');
    assert.notEqual(firstUrl, thirdUrl);
    await assert.rejects(fetch(thirdUrl));
    assert.deepEqual(await (await fetch(firstUrl)).json(), {
      kind: 'world',
      firstPerson: true,
      version: '1.21.4',
    });
  } finally {
    stopView(bot);
    stopAllViews();
    if (previousPath === undefined) delete process.env.VITAMINMCP_VIEWER_PATH;
    else process.env.VITAMINMCP_VIEWER_PATH = previousPath;
    await rm(dir, { recursive: true, force: true });
  }
});

test('inventory view escapes HTML in item names and lore before inserting table cells', async () => {
  const bot = fakeViewerBot({
    id: 2,
    title: 'Shop <Menu>',
    slots: [
      {
        name: 'paper',
        count: 1,
        customName: '<img src=x onerror=boom()>',
        customLore: ['<player> & "friends"'],
      },
    ],
  });

  try {
    const url = await view(bot, 'Tester1', 'inventory');
    const html = await (await fetch(url)).text();
    const scriptMatch = html.match(/<script>([\s\S]*?)<\/script>/);
    assert.ok(scriptMatch, 'expected inline script in inventory page');

    const elements = {
      '#title': { textContent: '' },
      '#items': { innerHTML: '' },
    };
    const scriptWithoutTimer = scriptMatch[1].replace(/refresh\(\);setInterval\(refresh,500\)/, '');
    const context = vm.createContext({
      fetch: (path) => fetch(new URL(path, url)),
      document: { querySelector: (selector) => elements[selector] },
    });
    vm.runInContext(scriptWithoutTimer, context);
    await context.refresh();

    assert.equal(elements['#title'].textContent, 'Shop <Menu>');
    assert.ok(!elements['#items'].innerHTML.includes('<img'), elements['#items'].innerHTML);
    assert.ok(!elements['#items'].innerHTML.includes('<player>'), elements['#items'].innerHTML);
    assert.match(elements['#items'].innerHTML, /&lt;img src=x onerror=boom\(\)&gt;/);
    assert.match(elements['#items'].innerHTML, /&lt;player&gt; &amp; &quot;friends&quot;/);
  } finally {
    stopView(bot);
    stopAllViews();
  }
});

test('respawning a bot with the same name closes the previous bot viewer', async (t) => {
  const created = [];
  t.mock.method(mineflayer, 'createBot', () => {
    const bot = fakeViewerBot();
    created.push(bot);
    setImmediate(() => bot.emit('spawn'));
    return bot;
  });

  const bots = new BotRegistry('127.0.0.1', 25565, '1.21.8');
  try {
    await bots.spawn('Tester1', '');
    const firstUrl = await bots.view('Tester1', 'inventory', 'third_person');
    assert.equal((await fetch(firstUrl)).status, 200);

    await bots.spawn('Tester1', '');
    assert.equal(created.length, 2);
    await assert.rejects(fetch(firstUrl));
  } finally {
    bots.shutdown();
    stopAllViews();
  }
});
