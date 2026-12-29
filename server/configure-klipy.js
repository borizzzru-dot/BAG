'use strict';
// Root-only provisioning utility. Read the app key and developer password from
// stdin, never arguments, source, shell history or logs. Use a silent terminal
// (stty -echo) or a secure secret-input mechanism. Two input lines, then EOF.
const fs = require('node:fs');
const crypto = require('node:crypto');
const path = require('node:path');
const { fingerprint, parseConfig, atomicPrivateJson, PASSWORD_OPTIONS } = require('./klipy-provision');
function setup(owner, usersPath, output, gid, input) {
  if (!/^[a-z0-9_]{4,20}$/.test(owner) || !Number.isInteger(gid) || gid < 0) throw Error('Invalid owner or group');
  const lines = input.replace(/\r/g,'').split('\n');
  if (lines.at(-1) === '') lines.pop();
  if (lines.length !== 2 || !/^[A-Za-z0-9_-]{8,200}$/.test(lines[0]) || lines[1].length < 8 || lines[1].length > 128)
    throw Error('Invalid credential input');
  const ownerPubSha256 = fingerprint(JSON.parse(fs.readFileSync(usersPath,'utf8'))[owner]?.pub);
  if (!ownerPubSha256) throw Error('Owner must have an existing registered BAG public key');
  const passwordSalt = crypto.randomBytes(16).toString('hex');
  const passwordHash = crypto.scryptSync(lines[1],Buffer.from(passwordSalt,'hex'),32,PASSWORD_OPTIONS).toString('hex');
  const config = {schema:1,owner,ownerPubSha256,key:lines[0],passwordSalt,passwordHash};
  if (!parseConfig(config) || !atomicPrivateJson(output,config)) throw Error('Private config write failed');
  // The parent directory must be root-owned, not writable by the service.
  // Root uses a dedicated readable service group; no world access.
  fs.chownSync(output,0,gid);
  fs.chmodSync(output,0o640);
}
if (require.main === module) {
  try {
    const [owner,usersPath,output,gid] = process.argv.slice(2);
    if (process.argv.length !== 6 || process.getuid?.() !== 0) throw Error('Run as root: owner users-file config-file service-gid');
    const dir = fs.statSync(path.dirname(output));
    if (!dir.isDirectory() || dir.uid !== 0 || (dir.mode & 0o027)) throw Error('Unsafe config directory ownership/mode');
    // Limit secret input; never echo it even on malformed or failed setup.
    const buf = Buffer.alloc(1024); let total=0;
    while(total<buf.length){const n=fs.readSync(0,buf,total,buf.length-total,null);if(!n)break;total+=n;}
    if(total===buf.length)throw Error('Secret input too large');
    try { setup(owner,usersPath,output,Number(gid),buf.subarray(0,total).toString('utf8')); }
    finally { buf.fill(0); }
    console.log('KLIPY owner configuration saved (credentials hidden).');
  } catch(e) { console.error('KLIPY setup failed:', e.name === 'Error' && /^Invalid|^Owner|^Private|^Run as root|^Unsafe|^Secret/.test(e.message) ? e.message : 'configuration or filesystem error'); process.exitCode=1; }
}
module.exports = { setup };
