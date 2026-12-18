#!/usr/bin/env node
// megalooper as a tool for an AI app: the Claude Desktop extension's bridge,
// an MCP server over stdio (docs/ai.md). It does what tools/megalooper-mcp.py
// does, in Node, because Claude Desktop runs its extensions' Node itself: an
// extension then needs nothing installed. Node's own modules only.
//
// It knows no music. It turns the app's tool calls into requests to
// megalooper (classes/MegaRemote.sc): the request a JSON file in megalooper's
// remote folder, an OSC message to megalooper's port naming it with the
// token, the answer a reply file there. Where megalooper listens, and the
// token, it reads from remote.json, which megalooper writes while AI APPS
// is switched on in its Setup view (MEGALOOPER_REMOTE names another file).
// The tools it offers are mcp-tools.json's: beside this file in the
// extension, tools/mcp-tools.json in the repository. The players' briefs,
// their standing instructions for the AI in a set, it offers as MCP prompts,
// read from the briefs folder in megalooper's folder (MEGALOOPER_BRIEFS names
// another), so the app's menu has them with megalooper closed; after the AI
// saves one (save_brief) the app is told the list changed.
'use strict';

const crypto = require('crypto');
const dgram = require('dgram');
const fs = require('fs');
const os = require('os');
const path = require('path');
const readline = require('readline');

const SPEC = JSON.parse(fs.readFileSync(
  [path.join(__dirname, 'mcp-tools.json'), path.join(__dirname, '..', '..', 'mcp-tools.json')]
    .find((p) => fs.existsSync(p)), 'utf8'));
const TOOL_NAMES = SPEC.tools.map((t) => t.name);
const PASSED_ON = new Set(SPEC.passedOn);
const ALWAYS_KEPT = new Set(['format', 'version', 'profile', 'standalone', 'tempo', 'aiChanges', 'aiChangeLabels', 'aiMoves', 'cue']);
const REPLY_TIMEOUT = Number(process.env.MEGALOOPER_REPLY_TIMEOUT) || 10;
// What a brief file says it is (MegaRemote.briefFormat), and the newest
// version this bridge reads.
const BRIEF_FORMAT = 'megalooper brief';
const BRIEF_NEWEST = 1;
const POLL_MS = 20;
// wait_for_cue: how often it asks megalooper for the cue count, and how long
// it waits at most (an app's call gives up after about a minute).
const CUE_POLL_MS = (Number(process.env.MEGALOOPER_CUE_POLL) || 0.25) * 1000;
const CUE_WAIT_DEFAULT = 30;
const CUE_WAIT_MAX = 50;

class NotReachable extends Error {}

// ---- megalooper's side ----------------------------------------------------------

function userRoot() {
  const base = process.platform === 'darwin'
    ? path.join(os.homedir(), 'Library', 'Application Support', 'SuperCollider')
    : path.join(process.env.XDG_DATA_HOME || path.join(os.homedir(), '.local', 'share'), 'SuperCollider');
  return path.join(base, 'megalooper');
}

function handshakePath() {
  return process.env.MEGALOOPER_REMOTE || path.join(userRoot(), 'remote.json');
}

function readHandshake() {
  const p = handshakePath();
  let hs;
  try {
    hs = JSON.parse(fs.readFileSync(p, 'utf8'));
  } catch (e) {
    if (e.code === 'ENOENT') {
      throw new NotReachable(`megalooper is not running, or AI apps are not let in (no ${p}). Start megalooper, `
        + 'switch AI APPS on in its Setup view, then ask again.');
    }
    throw new NotReachable(`megalooper's handshake ${p} can't be read (${e.message}).`);
  }
  if (!hs || hs.format !== 'megalooper remote' || !Number.isInteger(hs.port) || !hs.token || !hs.dir) {
    throw new NotReachable(`${p} is not megalooper's handshake.`);
  }
  return hs;
}

function pidAlive(pid) {
  if (!Number.isInteger(pid)) return true;
  try {
    process.kill(pid, 0);
    return true;
  } catch (e) {
    return e.code !== 'ESRCH';
  }
}

function oscString(s) {
  const b = Buffer.from(s + '\0', 'utf8');
  return Buffer.concat([b, Buffer.alloc((4 - (b.length % 4)) % 4)]);
}

function oscMessage(address, ...strings) {
  return Buffer.concat([oscString(address), oscString(',' + 's'.repeat(strings.length)), ...strings.map(oscString)]);
}

function send(port, message) {
  return new Promise((resolve, reject) => {
    const sock = dgram.createSocket('udp4');
    sock.send(message, port, '127.0.0.1', (err) => {
      sock.close();
      if (err) reject(err); else resolve();
    });
  });
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// megalooper's answer to `command`: its result, or a NotReachable.
async function ask(command, args) {
  const hs = readHandshake();
  const rid = 'mcp-' + crypto.randomBytes(16).toString('hex');
  const req = path.join(hs.dir, rid + '.request.json');
  const rep = path.join(hs.dir, rid + '.reply.json');
  const body = { command };
  if (args !== undefined) body.args = args;
  try {
    fs.writeFileSync(req + '.tmp', JSON.stringify(body));
    fs.renameSync(req + '.tmp', req);
  } catch (e) {
    throw new NotReachable(`the request could not be written to ${hs.dir} (${e.message}).`);
  }
  let reply;
  try {
    await send(hs.port, oscMessage(hs.oscPath || '/megalooper/remote', hs.token, rid));
    const deadline = Date.now() + REPLY_TIMEOUT * 1000;
    while (!fs.existsSync(rep)) {
      if (Date.now() > deadline) {
        if (!pidAlive(hs.pid)) {
          throw new NotReachable(`megalooper is not running (it quit without removing ${handshakePath()}). `
            + 'Start it, switch AI APPS on in its Setup view, then ask again.');
        }
        throw new NotReachable(`megalooper did not answer in ${REPLY_TIMEOUT} s. Is it busy, or stuck? `
          + 'Restarting it writes a new handshake.');
      }
      await sleep(POLL_MS);
    }
    reply = JSON.parse(fs.readFileSync(rep, 'utf8'));
  } finally {
    for (const p of [req, rep]) {
      try { fs.unlinkSync(p); } catch (e) { /* gone already */ }
    }
  }
  if (!reply || typeof reply !== 'object' || Array.isArray(reply)) {
    throw new NotReachable("megalooper's answer was not understood.");
  }
  if (!reply.ok) throw new NotReachable(reply.error || 'megalooper refused the request.');
  return reply.result;
}

// ---- the briefs, as prompts ---------------------------------------------------------

function briefsDir() {
  return process.env.MEGALOOPER_BRIEFS || path.join(userRoot(), 'briefs');
}

// The briefs in the folder, {slug: brief}; a file that is no brief, or one
// from a newer megalooper, is left out.
function readBriefs() {
  const out = {};
  let names;
  try {
    names = fs.readdirSync(briefsDir()).sort();
  } catch (e) {
    return out;
  }
  for (const fn of names) {
    if (!fn.endsWith('.json')) continue;
    let b;
    try {
      b = JSON.parse(fs.readFileSync(path.join(briefsDir(), fn), 'utf8'));
    } catch (e) {
      continue;
    }
    if (!b || typeof b !== 'object' || Array.isArray(b) || b.format !== BRIEF_FORMAT) continue;
    const version = 'version' in b ? b.version : 1;
    if (!Number.isInteger(version) || version > BRIEF_NEWEST) continue;
    if (typeof b.text !== 'string' || !b.text.trim()) continue;
    out[fn.slice(0, -'.json'.length)] = b;
  }
  return out;
}

// A brief as prompts/list has it: its file's slug, its name, its line.
function promptOf(slug, brief) {
  const name = typeof brief.name === 'string' && brief.name.trim() ? brief.name : slug;
  const about = typeof brief.description === 'string' ? brief.description.trim() : '';
  return { name: slug, title: name, description: about || `A brief for the AI: ${name}` };
}

function listPrompts() {
  const lower = (s) => s.toLowerCase();
  return Object.entries(readBriefs()).map(([s, b]) => promptOf(s, b))
    .sort((a, b) => (lower(a.title) < lower(b.title) ? -1 : lower(a.title) > lower(b.title) ? 1
      : a.name < b.name ? -1 : a.name > b.name ? 1 : 0));
}

// A brief as prompts/get has it, or null when there is none of that name.
function getPrompt(name) {
  const briefs = readBriefs();
  if (typeof name !== 'string' || !Object.prototype.hasOwnProperty.call(briefs, name)) return null;
  return {
    description: promptOf(name, briefs[name]).description,
    messages: [{ role: 'user', content: { type: 'text', text: briefs[name].text } }],
  };
}

// ---- the tools ----------------------------------------------------------------------

// The text of a tool's answer, and whether it is an error.
async function callTool(name, args) {
  args = args || {};
  try {
    if (name === 'get_context') {
      let ctx = await ask('context');
      const parts = args.parts;
      if (Array.isArray(parts) && parts.length && ctx && typeof ctx === 'object') {
        const keep = new Set([...ALWAYS_KEPT, ...parts]);
        ctx = Object.fromEntries(Object.entries(ctx).filter(([k]) => keep.has(k)));
      }
      return [JSON.stringify(ctx), false];
    }
    if (name === 'describe') return [JSON.stringify(await ask('describe', { topic: args.topic })), false];
    if (name === 'wait_for_cue') return [JSON.stringify(await waitForCue(args)), false];
    if (PASSED_ON.has(name)) return [JSON.stringify(await ask(name, args)), false];
    return [`There is no tool ${name}.`, true];
  } catch (e) {
    if (e instanceof NotReachable) return [e.message, true];
    throw e;
  }
}

// The next cue after `after` (the count now when not given), asked for every
// CUE_POLL_MS, or none after `seconds`. The waiting is here, not in
// megalooper: it answers every request at once.
async function waitForCue(args) {
  let seconds = typeof args.seconds === 'number' && Number.isFinite(args.seconds) ? args.seconds : CUE_WAIT_DEFAULT;
  seconds = Math.min(Math.max(seconds, 1), CUE_WAIT_MAX);
  const start = Date.now();
  let cue = await ask('cue');
  const after = Number.isInteger(args.after) ? args.after : (cue.count || 0);
  for (;;) {
    if ((cue.count || 0) > after) {
      return { cue: cue.last ?? null, count: cue.count, waited: Math.round((Date.now() - start) / 100) / 10 };
    }
    if (Date.now() - start >= seconds * 1000) {
      return { cue: null, count: cue.count, waited: Math.round(seconds * 10) / 10,
        about: 'No cue came. Call wait_for_cue again to keep waiting (with after: count).' };
    }
    await sleep(CUE_POLL_MS);
    cue = await ask('cue');
  }
}

// ---- MCP: JSON-RPC 2.0, one message a line ----------------------------------------------

const result = (id, r) => ({ jsonrpc: '2.0', id, result: r });
const error = (id, code, message) => ({ jsonrpc: '2.0', id, error: { code, message } });

// The response to one message, or null for a notification; an array when a
// notification follows it (a brief saved: the prompts changed).
async function handle(msg) {
  if (!msg || typeof msg !== 'object' || Array.isArray(msg) || msg.jsonrpc !== '2.0' || typeof msg.method !== 'string') {
    return error(msg && typeof msg === 'object' && !Array.isArray(msg) && 'id' in msg ? msg.id : null, -32600, 'Invalid Request');
  }
  if (!('id' in msg)) return null;
  const { method, id } = msg;
  const params = msg.params || {};
  if (method === 'initialize') {
    const asked = params.protocolVersion;
    return result(id, {
      protocolVersion: SPEC.protocolVersions.includes(asked) ? asked : SPEC.protocolVersions[0],
      capabilities: { tools: { listChanged: false }, prompts: { listChanged: true } },
      serverInfo: { name: SPEC.serverName, version: SPEC.serverVersion },
      instructions: SPEC.instructions,
    });
  }
  if (method === 'ping') return result(id, {});
  if (method === 'tools/list') return result(id, { tools: SPEC.tools });
  if (method === 'tools/call') {
    if (!TOOL_NAMES.includes(params.name)) return error(id, -32602, `Unknown tool: ${params.name}`);
    const [text, isError] = await callTool(params.name, params.arguments);
    const out = result(id, { content: [{ type: 'text', text }], isError });
    if (params.name === 'save_brief' && !isError) {
      return [out, { jsonrpc: '2.0', method: 'notifications/prompts/list_changed' }];
    }
    return out;
  }
  if (method === 'prompts/list') return result(id, { prompts: listPrompts() });
  if (method === 'prompts/get') {
    const got = getPrompt(params.name);
    return got ? result(id, got) : error(id, -32602, `Unknown prompt: ${params.name}`);
  }
  return error(id, -32601, `Method not found: ${method}`);
}

function serve() {
  const rl = readline.createInterface({ input: process.stdin, terminal: false });
  // One message at a time, in the order they came: an answer waits for the
  // one before it.
  let chain = Promise.resolve();
  rl.on('line', (line) => {
    line = line.trim();
    if (!line) return;
    chain = chain.then(async () => {
      let msg;
      let out;
      try {
        msg = JSON.parse(line);
      } catch (e) {
        out = error(null, -32700, 'Parse error');
      }
      if (out === undefined) {
        try {
          out = await handle(msg);
        } catch (e) { // a bug here must not end the session
          process.stderr.write(`megalooper-mcp: ${e && e.stack ? e.stack : e}\n`);
          out = error(msg && typeof msg === 'object' && 'id' in msg ? msg.id : null, -32603, 'Internal error');
        }
      }
      for (const o of Array.isArray(out) ? out : out ? [out] : []) process.stdout.write(JSON.stringify(o) + '\n');
    });
  });
}

// Whether this file was started as the server: by `node index.js`, or by a
// host that loads it with import() after naming it in process.argv[1], as
// Claude Desktop's own Node does (its mcp-runtime/nodeHost.js), where
// require.main is the host and not this file. A program that only requires
// it, for its functions, starts no server.
function startedAsServer() {
  if (require.main === module) return true;
  const named = process.argv[1];
  if (!named) return false;
  try {
    return fs.realpathSync(path.resolve(named)) === fs.realpathSync(__filename);
  } catch (e) {
    return false;
  }
}

module.exports = { oscMessage, handle, callTool, startedAsServer, listPrompts, getPrompt };

if (startedAsServer()) serve();
