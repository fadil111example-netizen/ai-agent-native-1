// Jembatan: MCP stdio (rea mcp) -> HTTP di 127.0.0.1. Tanpa dependensi.
import http from 'node:http';
import { spawn } from 'node:child_process';
import { createInterface } from 'node:readline';
import { timingSafeEqual } from 'node:crypto';

const TOKEN = process.env.APP_TOKEN ?? '';
const PORT = Number(process.env.PORT || 7860);
if (TOKEN.length < 32) { console.error('APP_TOKEN minimal 32 karakter'); process.exit(1); }

const child = spawn('rea', ['mcp'], {
  env: { ...process.env, REA_MCP_INPUT_SCHEMA_PROFILE: 'compact', REA_MCP_OUTPUT_SCHEMA_PROFILE: 'compact' },
  stdio: ['pipe', 'pipe', 'inherit'],
});
child.on('exit', c => { console.error('rea berhenti, kode', c); process.exit(1); });

let next = 1;
const pending = new Map(); // id internal -> { id asli, selesai }
createInterface({ input: child.stdout }).on('line', line => {
  let m; try { m = JSON.parse(line); } catch { return; }
  const p = pending.get(m.id);
  if (p) { pending.delete(m.id); m.id = p.orig; p.done(m); }
});

const authed = h => {
  const a = Buffer.from(h ?? ''), b = Buffer.from(`Bearer ${TOKEN}`);
  return a.length === b.length && timingSafeEqual(a, b);
};

http.createServer((req, res) => {
  if (req.url === '/health') return void res.end('ok');
  if (!authed(req.headers.authorization)) return void res.writeHead(401).end();
  if (req.method !== 'POST' || req.url !== '/mcp') return void res.writeHead(404).end();
  let raw = '';
  req.on('data', d => { raw += d; if (raw.length > 4e6) req.destroy(); });
  req.on('end', () => {
    let m; try { m = JSON.parse(raw); } catch { return void res.writeHead(400).end(); }
    if (m.id === undefined) { child.stdin.write(JSON.stringify(m) + '\n'); return void res.writeHead(202).end(); }
    const id = next++;
    const timer = setTimeout(() => { pending.delete(id); res.writeHead(504).end(); }, 600_000);
    pending.set(id, { orig: m.id, done: r => {
      clearTimeout(timer);
      res.writeHead(200, { 'Content-Type': 'application/json', 'Mcp-Session-Id': 'rea-bridge' }).end(JSON.stringify(r));
    } });
    child.stdin.write(JSON.stringify({ ...m, id }) + '\n');
  });
}).listen(PORT, '127.0.0.1', () => console.log(`REA bridge aktif di http://127.0.0.1:${PORT}/mcp`));
