import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';

import {
  assetPath,
  ensureAsset,
  ensureJar,
  jarPath,
  MCP_SERVER_JAR,
  VIEWER_ASSET,
} from '../lib/jars.mjs';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const CHECKSUMS_FILE = path.join(HERE, '..', 'checksums.json');
const TEST_VERSION = '9.9.9-test';

async function withMockDownloadEnv(mockFetch, fn) {
  const prevHome = process.env.VITAMINMCP_HOME;
  const prevFetch = globalThis.fetch;
  const tmpHome = await fs.mkdtemp(path.join(os.tmpdir(), 'vitaminmcp-jars-test-'));
  let createdChecksums = false;
  let originalChecksums = null;

  try {
    try {
      originalChecksums = await fs.readFile(CHECKSUMS_FILE, 'utf8');
    } catch {
      createdChecksums = true;
    }

    await fs.writeFile(
      CHECKSUMS_FILE,
      JSON.stringify({
        version: TEST_VERSION,
        jars: { [MCP_SERVER_JAR]: '0'.repeat(64) },
        assets: { [VIEWER_ASSET]: '0'.repeat(64) },
      }),
    );

    process.env.VITAMINMCP_HOME = tmpHome;
    globalThis.fetch = mockFetch;

    await fn();
  } finally {
    globalThis.fetch = prevFetch;
    if (prevHome === undefined) delete process.env.VITAMINMCP_HOME;
    else process.env.VITAMINMCP_HOME = prevHome;

    if (createdChecksums) {
      await fs.rm(CHECKSUMS_FILE, { force: true });
    } else if (originalChecksums !== null) {
      await fs.writeFile(CHECKSUMS_FILE, originalChecksums);
    }
    await fs.rm(tmpHome, { recursive: true, force: true });
  }
}

async function exists(file) {
  try {
    await fs.access(file);
    return true;
  } catch {
    return false;
  }
}

test('ensureJar removes .part marker when HTTP download returns non-OK status', async () => {
  await withMockDownloadEnv(
    async () => ({ ok: false, status: 503, statusText: 'Service Unavailable', body: null }),
    async () => {
      await assert.rejects(
        () => ensureJar(TEST_VERSION, MCP_SERVER_JAR),
        /Could not download mcp-server\.jar: 503 Service Unavailable/,
      );
      const partial = `${jarPath(TEST_VERSION, MCP_SERVER_JAR)}.part`;
      assert.equal(await exists(partial), false, 'stale .part file must be removed');
    },
  );
});

test('ensureJar removes .part marker when fetch rejects with a network error', async () => {
  await withMockDownloadEnv(
    async () => {
      throw new TypeError('fetch failed');
    },
    async () => {
      await assert.rejects(
        () => ensureJar(TEST_VERSION, MCP_SERVER_JAR),
        /fetch failed/,
      );
      const partial = `${jarPath(TEST_VERSION, MCP_SERVER_JAR)}.part`;
      assert.equal(await exists(partial), false, 'stale .part file must be removed');
    },
  );
});

test('ensureAsset removes .part marker when fetch rejects with a network error', async () => {
  await withMockDownloadEnv(
    async () => {
      throw new TypeError('fetch failed');
    },
    async () => {
      await assert.rejects(
        () => ensureAsset(TEST_VERSION, VIEWER_ASSET),
        /fetch failed/,
      );
      const partial = `${assetPath(TEST_VERSION, VIEWER_ASSET)}.part`;
      assert.equal(await exists(partial), false, 'stale .part file must be removed');
    },
  );
});
