import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';

const SCRIPT = fileURLToPath(new URL('../scripts/stamp-checksums.mjs', import.meta.url));
const ASSETS = [
  'bot-runner-win-x64.exe',
  'bot-runner-linux-x64',
  'bot-runner-linux-arm64',
  'bot-runner-darwin-x64',
  'bot-runner-darwin-arm64',
  'bot-runner-viewer-win-x64.tgz',
];
const MODS = ['vitaminmcp-client-mod-1.21.8.jar', 'vitaminmcp-client-mod-26.1.2.jar'];
const sha256 = (text) => createHash('sha256').update(text).digest('hex');

test('pins the client mod of every version from the built files', async (t) => {
  const root = await repository(t);
  const dist = path.join(root, 'build/dist');
  await write(path.join(dist, 'mcp-server.jar'), 'server');
  for (const name of ASSETS) {
    await write(path.join(dist, name.endsWith('.tgz') ? 'assets' : 'runners', name), name);
  }
  await write(path.join(dist, 'client-mods', MODS[0]), MODS[0]);

  const missing = stamp(root, ['--dist', dist]);
  assert.equal(missing.status, 1);
  assert.match(missing.stderr, /holds no vitaminmcp-client-mod-26\.1\.2\.jar/);

  await write(path.join(dist, 'client-mods', MODS[1]), MODS[1]);
  assertStamped(stamp(root, ['--dist', dist]), await checksums(root));
});

test('pins the client mod of every version from what the release serves', async (t) => {
  const root = await repository(t);

  const missing = stamp(root, ['--tag', '9.8.7'], released(MODS.slice(0, 1)));
  assert.equal(missing.status, 1);
  assert.match(missing.stderr, /no sha256 asset named vitaminmcp-client-mod-26\.1\.2\.jar/);

  assertStamped(stamp(root, ['--tag', '9.8.7'], released(MODS)), await checksums(root));
});

test('refuses to publish without the hash of a client mod', async (t) => {
  const root = await repository(t);
  assert.equal(stamp(root, ['--tag', '9.8.7'], released(MODS)).status, 0);
  assert.equal(stamp(root, ['--verify']).status, 0);

  const stamped = await checksums(root);
  delete stamped.assets[MODS[1]];
  await write(path.join(root, 'npm/checksums.json'), JSON.stringify(stamped));

  const refused = stamp(root, ['--verify']);
  assert.equal(refused.status, 1);
  assert.match(refused.stderr, /no asset hash for vitaminmcp-client-mod-26\.1\.2\.jar/);
});

function assertStamped(run, stamped) {
  assert.equal(run.status, 0, run.stderr);
  assert.equal(stamped.version, '9.8.7');
  assert.deepEqual(stamped.assets,
    Object.fromEntries([...ASSETS, ...MODS].map((name) => [name, sha256(name)])));
}

async function repository(t) {
  const root = await fs.mkdtemp(path.join(os.tmpdir(), 'vitaminmcp-stamp-'));
  t.after(() => fs.rm(root, { recursive: true, force: true }));
  await write(path.join(root, 'npm/scripts/stamp-checksums.mjs'), await fs.readFile(SCRIPT));
  await write(path.join(root, 'build-logic/src/main/kotlin/vitaminmcp.java-conventions.gradle.kts'),
    'version = "9.8.7"\n');
  await write(path.join(root, 'client/client-mod/versions/README.txt'), 'not a version');
  for (const version of ['1.21.8', '26.1.2']) {
    await write(path.join(root, 'client/client-mod/versions', version, 'gradle.properties'), '');
  }
  for (const manifest of ['npm/package.json', 'server.json', 'claude-code/.claude-plugin/plugin.json',
    '.claude-plugin/marketplace.json']) {
    await write(path.join(root, manifest), '{}');
  }
  await fs.mkdir(path.join(root, 'bot/bot-runner-node/src'), { recursive: true });
  return root;
}

async function write(file, content) {
  await fs.mkdir(path.dirname(file), { recursive: true });
  await fs.writeFile(file, content);
}

async function checksums(root) {
  return JSON.parse(await fs.readFile(path.join(root, 'npm/checksums.json'), 'utf8'));
}

function released(mods) {
  const assets = ['mcp-server.jar', ...ASSETS, ...mods]
    .map((name) => ({ name, digest: `sha256:${sha256(name)}` }));
  const answer = `new Response(${JSON.stringify(JSON.stringify({ assets }))})`;
  return ['--import', `data:text/javascript,${encodeURIComponent(
    `globalThis.fetch = async () => ${answer};`)}`];
}

function stamp(root, args, node = []) {
  return spawnSync(process.execPath,
    [...node, path.join(root, 'npm/scripts/stamp-checksums.mjs'), ...args], { encoding: 'utf8' });
}
