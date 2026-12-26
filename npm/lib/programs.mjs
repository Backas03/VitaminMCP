import { accessSync, constants, statSync } from 'node:fs';
import path from 'node:path';

const WINDOWS = process.platform === 'win32';
const DEFAULT_PATH = WINDOWS ? '' : '/usr/bin:/bin';

export function isFullPath(file) {
  return WINDOWS ? /^(?:[a-z]:[\\/]|[\\/]{2})/i.test(file) : path.isAbsolute(file);
}

export function isUsableSetting(file) {
  return !WINDOWS || isFullPath(file);
}

export function onPath(name, env = process.env) {
  for (const entry of (env.PATH ?? DEFAULT_PATH).split(path.delimiter)) {
    const directory = WINDOWS ? entry.replace(/^"(.*)"$/, '$1') : entry;
    if (!isFullPath(directory) || (WINDOWS && isAddedByNpx(directory))) continue;
    const file = path.join(directory, name);
    if (isProgram(file)) return file;
  }
  return null;
}

export function system32(...parts) {
  const root = process.env.SystemRoot;
  return path.win32.join(root && isFullPath(root) ? root : 'C:\\Windows', 'System32', ...parts);
}

export function findTar() {
  if (!WINDOWS) return onPath('tar');
  const tar = system32('tar.exe');
  return isProgram(tar) ? tar : null;
}

function isAddedByNpx(directory) {
  return /[\\/]node_modules[\\/]\.bin[\\/]*$/i.test(directory);
}

function isProgram(file) {
  try {
    accessSync(file, constants.X_OK);
    return statSync(file).isFile();
  } catch {
    return false;
  }
}
