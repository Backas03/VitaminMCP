import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';

import { checkJava } from '../lib/java.mjs';
import { findNode } from '../lib/node.mjs';
import { onPath } from '../lib/programs.mjs';

const WINDOWS = process.platform === 'win32';
const JAVA = WINDOWS ? 'java.exe' : 'java';
const NODE = WINDOWS ? 'node.exe' : 'node';
const TAR = WINDOWS ? 'tar.exe' : 'tar';
const NAMES = [JAVA, NODE, TAR, 'npm.cmd'];

test('finds every program by its full path', async (t) => {
  const { project, installed } = await folders(t);
  const found = inTheProject(project, ['', '.', 'bin', installed]);

  assert.equal(found.java, path.join(installed, JAVA));
  assert.equal(found.node, process.execPath);
  assert.equal(found.npm, path.join(installed, 'npm.cmd'));
  assert.equal(found.tar, WINDOWS
    ? path.join(process.env.SystemRoot, 'System32', 'tar.exe')
    : path.join(installed, 'tar'));
});

test('takes only absolute PATH entries', async (t) => {
  const { project } = await folders(t);
  const found = inTheProject(project, ['', '.', 'bin']);

  assert.equal(found.java, null);
  assert.equal(found.npm, null);
  assert.equal(found.node, process.execPath);
});

test('searches PATH without its node_modules/.bin entries', async (t) => {
  const { project, installed } = await folders(t);
  const added = path.join(project, 'node_modules', '.bin');
  await programs(added);
  const found = inTheProject(project, [added, `${added}${path.sep}`, installed]);

  assert.equal(found.java, path.join(installed, JAVA));
  assert.equal(inTheProject(project, [added]).java, null);
});

test('uses the installed java', async (t) => {
  const real = onPath(JAVA);
  if (!real) return t.skip('no java on PATH');
  const { project } = await folders(t);
  const found = inTheProject(project, ['', '.', 'bin', path.dirname(real)]);

  assert.equal(found.java, real);
  assert.notEqual(found.usable.version, undefined, JSON.stringify(found.usable));
});

test('says what to install when there is no java', () => {
  const { ok, message } = checkJava(null);

  assert.equal(ok, false);
  assert.match(message, /No Java found/);
  assert.match(message, /Install a JDK .* or point JAVA_HOME at one/);
});

test('uses the running Node unless the person set another', async (t) => {
  const { project, installed } = await folders(t);
  const said = [];
  const node = (VITAMINMCP_NODE) => findNode({
    env: { VITAMINMCP_NODE, PATH: ['.', installed].join(path.delimiter) },
    execPath: '/running/node',
    say: (line) => said.push(line),
  });

  assert.equal(node(undefined), '/running/node');
  assert.equal(node(path.join(project, NODE)), path.join(project, NODE));
  assert.equal(node('node'), path.join(installed, NODE));
  assert.deepEqual(said, []);

  assert.equal(node('node-that-is-nowhere'), '/running/node');
  assert.match(said[0], /VITAMINMCP_NODE is node-that-is-nowhere.*Using \/running\/node/);
  if (WINDOWS) {
    assert.equal(node('.\\node.exe'), '/running/node');
    assert.equal(said.length, 2);
  }
});

async function folders(t) {
  const root = await fs.realpath(await fs.mkdtemp(path.join(os.tmpdir(), 'vitaminmcp-programs-')));
  t.after(() => fs.rm(root, { recursive: true, force: true }));
  const project = path.join(root, 'project');
  const installed = path.join(root, 'installed');
  for (const directory of [project, path.join(project, 'bin'), installed]) {
    await programs(directory);
  }
  return { project, installed };
}

async function programs(directory) {
  await fs.mkdir(directory, { recursive: true });
  for (const name of NAMES) {
    await fs.writeFile(path.join(directory, name), 'not a program', { mode: 0o755 });
  }
}

function inTheProject(project, entries) {
  const lib = (name) => JSON.stringify(new URL(`../lib/${name}.mjs`, import.meta.url).href);
  const script = `
    import { checkJava, findJava } from ${lib('java')};
    import { findNode } from ${lib('node')};
    import { findTar, onPath } from ${lib('programs')};
    const java = findJava();
    process.stdout.write(JSON.stringify({
      java, usable: checkJava(java), node: findNode(), npm: onPath('npm.cmd'), tar: findTar(),
    }));
  `;
  const env = Object.fromEntries(Object.entries(process.env)
    .filter(([name]) => !/^(?:path|java_home|vitaminmcp_node)$/i.test(name)));
  env.PATH = entries.join(path.delimiter);
  const child = spawnSync(process.execPath, ['--input-type=module', '-e', script], {
    cwd: project, env, encoding: 'utf8',
  });
  assert.equal(child.status, 0, child.stderr);
  return JSON.parse(child.stdout);
}
