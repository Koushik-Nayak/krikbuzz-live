// Usage: node scripts/load-test.mjs [baseUrl] [clients] [seconds]
const base = process.argv[2] || 'https://krikbuzz-live-yav3.onrender.com';
const N = +(process.argv[3] || 50);
const RUN_MS = +(process.argv[4] || 60) * 1000;
const wsBase = base.replace(/^http/, 'ws');

const { balls } = await (await fetch(`${base}/api/matches/demo/balls?since=0`)).json();
const start = balls.length ? balls.at(-1).seq : 0;
console.log(`Starting after seq ${start} with ${N} clients for ${RUN_MS / 1000}s`);

const arrivals = new Map();           // seq -> arrival times (clients 1..N-1)
const clients = Array.from({ length: N }, (_, id) => ({ id, seqs: [], errors: 0 }));

function open(c, since) {
  c.ws = new WebSocket(`${wsBase}/ws?matchId=demo&since=${since}`);
  c.ws.onmessage = e => {
    const m = JSON.parse(e.data);
    if (m.type !== 'ball') return;
    c.seqs.push(m.seq);
    if (c.id === 0) return;           // client 0 reconnects, so its times are not comparable
    if (!arrivals.has(m.seq)) arrivals.set(m.seq, []);
    arrivals.get(m.seq).push(Date.now());
  };
  c.ws.onerror = () => c.errors++;
}

clients.forEach(c => open(c, start));

// client 0 drops for 6 seconds, then reconnects with the last seq it saw
setTimeout(() => clients[0].ws.close(), 10000);
setTimeout(() => open(clients[0], clients[0].seqs.at(-1) ?? start), 16000);

setTimeout(() => {
  clients.forEach(c => c.ws.close());
  const seqs = [...arrivals.keys()].sort((a, b) => a - b);
  const complete = seqs.filter(s => arrivals.get(s).length === N - 1);
  const spreads = complete.map(s => Math.max(...arrivals.get(s)) - Math.min(...arrivals.get(s)));
  const worst = Math.max(0, ...spreads);
  const lost = clients.slice(1).filter(c => c.seqs.length !== seqs.length || c.errors).length;
  const c0 = clients[0].seqs;
  const c0ok = c0.length > 0 && c0.every((s, i) => s === start + 1 + i);

  console.log(`Balls seen: ${seqs.length}; delivered to all ${N - 1} clients: ${complete.length}`);
  console.log(`Worst gap between first and last client: ${worst} ms (limit 1000 ms)`);
  console.log(`Clients that missed a ball or errored: ${lost}`);
  console.log(`Reconnect client got every ball, in order, no duplicates: ${c0ok ? 'YES' : 'NO'} (${c0.length} balls)`);
  console.log(worst < 1000 && lost === 0 && c0ok && complete.length > 0 ? 'RESULT: PASS' : 'RESULT: FAIL');
  process.exit(0);
}, RUN_MS);
