'use strict';
// The public APK never contains the shared app key or developer password.
// Only authenticated, pinned BAG accounts receive an ephemeral client key;
// all actual KLIPY API and media requests still originate from the client.
const fs = require('node:fs');
const crypto = require('node:crypto');
const path = require('node:path');
const { promisify } = require('node:util');
const scrypt = promisify(crypto.scrypt);
const ID = /^[a-z0-9_]{4,20}$/;
const KEY = /^[A-Za-z0-9_-]{8,200}$/;
const HEX = /^[a-f0-9]{64}$/;
const SALT = /^[a-f0-9]{32}$/;
const TOKEN = /^[a-f0-9]{64}$/;
const MAX_ACCOUNTS = 10;
const matches = (re, value) => typeof value === 'string' && re.test(value);
const MAX_CONFIG = 8192;
const SESSION_MS = 2 * 60 * 1000;
const PASSWORD_OPTIONS = { N: 16384, r: 8, p: 1, maxmem: 32 * 1024 * 1024 };
const fingerprint = pub => typeof pub === 'string' && pub.length >= 80 && pub.length <= 512
  ? crypto.createHash('sha256').update(pub, 'utf8').digest('hex') : null;

// No symlinks, public/world-readable data, writable group, or oversized inputs.
// A root-owned 0640 configuration may be read by the dedicated service group.
function readPrivateJson(file) {
  let fd;
  try {
    fd = fs.openSync(file, fs.constants.O_RDONLY | fs.constants.O_NOFOLLOW | fs.constants.O_NONBLOCK);
    const st = fs.fstatSync(fd);
    if (!st.isFile() || st.size < 2 || st.size > MAX_CONFIG || (st.mode & 0o037)) return null;
    const buf = Buffer.alloc(MAX_CONFIG + 1);
    const n = fs.readSync(fd, buf, 0, buf.length, 0);
    if (n > MAX_CONFIG || n !== st.size) return null;
    return JSON.parse(buf.subarray(0, n).toString('utf8'));
  } catch (_) { return null; }
  finally { if (fd !== undefined) try { fs.closeSync(fd); } catch (_) {} }
}
function parseConfig(c) {
  return c && c.schema === 1 && matches(KEY,c.key) && matches(ID,c.owner) &&
    matches(HEX,c.ownerPubSha256) && matches(SALT,c.passwordSalt) && matches(HEX,c.passwordHash) ? c : null;
}
function tokenEq(a, b) {
  return typeof a === 'string' && typeof b === 'string' && TOKEN.test(a) && TOKEN.test(b) &&
    crypto.timingSafeEqual(Buffer.from(a, 'hex'), Buffer.from(b, 'hex'));
}
function atomicPrivateJson(file, value) {
  const tmp = file + '.' + crypto.randomBytes(8).toString('hex') + '.tmp';
  let fd;
  try {
    fd = fs.openSync(tmp, 'wx', 0o600);
    fs.writeFileSync(fd, JSON.stringify(value), 'utf8');
    fs.fsyncSync(fd); fs.closeSync(fd); fd = undefined;
    fs.renameSync(tmp, file);
    const dir = fs.openSync(path.dirname(file), 'r');
    try { fs.fsyncSync(dir); } finally { fs.closeSync(dir); }
    return true;
  } catch (_) { return false; }
  finally { if (fd !== undefined) try { fs.closeSync(fd); } catch (_) {} try { fs.unlinkSync(tmp); } catch (_) {} }
}

class KlipyProvision {
  constructor(configPath, accessPath, pubFor) {
    this.configPath = configPath; this.accessPath = accessPath; this.pubFor = pubFor;
    this.attempts = []; this.verifying = false;
  }
  config() {
    const cfg = parseConfig(readPrivateJson(this.configPath));
    return cfg && fingerprint(this.pubFor(cfg.owner)) === cfg.ownerPubSha256 ? cfg : null;
  }
  access(cfg) {
    const c = readPrivateJson(this.accessPath), out = new Map([[cfg.owner, cfg.ownerPubSha256]]);
    if (!c || c.schema !== 1 || c.owner !== cfg.owner || c.ownerPubSha256 !== cfg.ownerPubSha256 ||
        !c.accounts || Array.isArray(c.accounts) || typeof c.accounts !== 'object') return out;
    const pairs = Object.entries(c.accounts);
    if (pairs.length < 1 || pairs.length > MAX_ACCOUNTS || pairs.some(([id, hash]) => !ID.test(id) || !matches(HEX,hash)) ||
        c.accounts[cfg.owner] !== cfg.ownerPubSha256) return out;
    for (const [id, hash] of pairs) out.set(id, hash);
    return out;
  }
  keyFor(id) {
    const cfg = this.config(); if (!cfg) return null;
    const allowed = this.access(cfg).get(id);
    return allowed && fingerprint(this.pubFor(id)) === allowed ? cfg.key : null;
  }
  // Only the configured, pinned owner can start a password check. One slow
  // verification at a time and five attempts per 15 minutes protect this VPS.
  async authorize(id, password, now = Date.now()) {
    const cfg = this.config();
    if (!cfg || cfg.owner !== id || typeof password !== 'string' || password.length < 1 || password.length > 128 || this.verifying) return null;
    this.attempts = this.attempts.filter(t => now - t < 15 * 60 * 1000);
    if (this.attempts.length >= 5) return null;
    this.attempts.push(now); this.verifying = true;
    try {
      const result = await scrypt(password, Buffer.from(cfg.passwordSalt, 'hex'), 32, PASSWORD_OPTIONS);
      const current = this.config();
      if (!current || this.revision(current) !== this.revision(cfg) ||
          !crypto.timingSafeEqual(result, Buffer.from(cfg.passwordHash, 'hex'))) return null;
      const session = crypto.randomBytes(32).toString('hex');
      return { session, expires: Date.now() + SESSION_MS, revision: this.revision(cfg),
        key: cfg.key, accounts: [...this.access(cfg).keys()] };
    } catch (_) { return null; }
    finally { this.verifying = false; }
  }
  revision(cfg) {
    // Excludes runtime access list; a rotation of owner/key/password invalidates sessions.
    return crypto.createHash('sha256').update(JSON.stringify([cfg.owner,cfg.ownerPubSha256,cfg.key,cfg.passwordSalt,cfg.passwordHash])).digest('hex');
  }
  update(id, active, supplied, accounts, now = Date.now()) {
    const cfg = this.config();
    if (!cfg || cfg.owner !== id || !active || active.expires <= now || active.revision !== this.revision(cfg) ||
        !tokenEq(active.session, supplied) || !Array.isArray(accounts) || accounts.length < 1 ||
        accounts.length > MAX_ACCOUNTS || accounts.some(x => typeof x !== 'string' || !ID.test(x)) ||
        new Set(accounts).size !== accounts.length || !accounts.includes(cfg.owner)) return null;
    const pinned = Object.create(null), previous = this.access(cfg);
    for (const account of accounts) {
      const fp = fingerprint(this.pubFor(account));
      if (!fp || (previous.has(account) && previous.get(account) !== fp)) return null;
      pinned[account] = fp;
    }
    if (!atomicPrivateJson(this.accessPath, { schema: 1, owner: cfg.owner, ownerPubSha256: cfg.ownerPubSha256, accounts: pinned })) return null;
    return { session: active.session, key: cfg.key, accounts };
  }
}
module.exports = { KlipyProvision, fingerprint, parseConfig, atomicPrivateJson, PASSWORD_OPTIONS };
