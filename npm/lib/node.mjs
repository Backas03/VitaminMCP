import { spawnSync } from 'node:child_process';
import { existsSync } from 'node:fs';
import path from 'node:path';

import { isUsableSetting, onPath } from './programs.mjs';

export const REQUIRED_NODE = '18.17';

/** Finds an explicitly configured Node first, then the one running this launcher. */
export function findNode({ env = process.env, execPath = process.execPath, say = () => {} } = {}) {
  const configured = env.VITAMINMCP_NODE;
  if (!configured) return execPath;
  const found = configuredNode(configured, env);
  if (!found) {
    say(`VITAMINMCP_NODE is ${configured}, which is neither the full path of a Node nor the name `
      + `of one on PATH. Using ${execPath}.`);
  }
  return found ?? execPath;
}

function configuredNode(configured, env) {
  if (path.basename(configured) === configured) {
    const windowsName = process.platform === 'win32' && !path.extname(configured);
    return onPath(windowsName ? `${configured}.exe` : configured, env);
  }
  return isUsableSetting(configured) && existsSync(configured) ? path.resolve(configured) : null;
}

/** Checks Node before choosing the source runner path. */
export function checkNode(node) {
  const probe = spawnSync(node, ['--version'], { encoding: 'utf8' });
  if (probe.error) {
    return { ok: false, message: `No Node found. The hybrid runner needs Node ${REQUIRED_NODE} or later.` };
  }
  const match = `${probe.stdout || ''}${probe.stderr || ''}`.match(/v(\d+)(?:\.(\d+))?/);
  if (!match) return { ok: true, version: null };
  const major = Number(match[1]);
  const minor = Number(match[2] ?? 0);
  if (major < 18 || (major === 18 && minor < 17)) {
    return { ok: false, version: `${major}.${minor}`, message:
      `Node ${major}.${minor} is too old — the hybrid runner needs Node ${REQUIRED_NODE} or later.` };
  }
  return { ok: true, version: `${major}.${minor}` };
}

/** The release asset name for the current SEA target. */
export function runnerAssetName(platform = process.platform, arch = process.arch) {
  if (platform === 'win32' && arch === 'x64') return 'bot-runner-win-x64.exe';
  if (platform === 'linux' && arch === 'x64') return 'bot-runner-linux-x64';
  if (platform === 'linux' && arch === 'arm64') return 'bot-runner-linux-arm64';
  if (platform === 'darwin' && arch === 'x64') return 'bot-runner-darwin-x64';
  if (platform === 'darwin' && arch === 'arm64') return 'bot-runner-darwin-arm64';
  throw new Error(`No VitaminMCP runner asset exists for ${platform}-${arch}.`);
}

/** The optional world-view asset for the platforms currently published. */
export function viewerAssetName(platform = process.platform, arch = process.arch) {
  if (platform === 'win32' && arch === 'x64') return 'bot-runner-viewer-win-x64.tgz';
  if (platform === 'linux' || platform === 'darwin') {
    throw new Error(
      `Optional world viewer assets for ${platform}-${arch} are planned but not released yet. `
        + 'Set VITAMINMCP_VIEWER_PATH to a local prismarine-viewer sidecar.',
    );
  }
  throw new Error(`No VitaminMCP world viewer asset exists for ${platform}-${arch}.`);
}
