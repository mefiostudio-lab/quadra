/* ---------- Strategy ----------
   Shared by the page and the Android background check, so both always agree.
   A signal only counts once its candle has closed. Divergences are confirmed "lb" candles after the turning point,
   so nothing here uses information that was not known at the time. */
const SRULE = { vote: 'Momentum vote', fast: 'Momentum vote, quicker exits', mix: 'Buy zone or RSI divergence', rsi: 'RSI divergence only', macd: 'MACD divergence only', note: 'My notes exactly', trend: 'Trend: 50 average over 150' };
const SPAR = [['vt', 'Momentum: RSI and MFI above', 50], ['vm', 'Momentum: price above this average', 50], ['vx', 'Momentum: sell when this many or fewer agree', 1], ['lb', 'Divergence lookback, candles', 5], ['ath', 'Percent below the peak', 50], ['rb', 'Great buy: RSI below', 35], ['sb', 'Great buy: Stoch below', 20], ['mb', 'Great buy: MFI below', 20], ['rb2', 'Incredible buy: RSI below', 30], ['sb2', 'Incredible buy: Stoch below', 10], ['mb2', 'Incredible buy: MFI below', 15], ['rs', 'Great sell: RSI above', 80], ['ss', 'Great sell: Stoch above', 85], ['ms', 'Great sell: MFI above', 80], ['rs2', 'Incredible sell: RSI above', 90], ['ss2', 'Incredible sell: Stoch above', 95], ['ms2', 'Incredible sell: MFI above', 90]];
const sdef = () => Object.fromEntries(SPAR.map(([k, , d]) => [k, d]));
/* tested stop: 10% under the buy price for Bitcoin and Ethereum, 15% for more volatile coins. 0 means no stop */
/* gold moves in slow, steady trends, so it gets its own rule (50 average over 150) and a tighter stop, 8% */
const isGold = id => /^(K:(XAUT|PAXG)\/USD|B:PAXGUSDT)$/.test(id);
const slFor = (id, own = {}) => own[id] ?? (isGold(id) ? 8 : /^K:(BTC|ETH)\//.test(id) ? 10 : 15);
const SIG = { stop: ['Stop loss level reached', -1, 'mom'], buy: ['Momentum buy', 1, 'mom'], sell: ['Momentum sell', -1, 'mom'], incr: ['Incredible buy zone', 1, 'zone'], great: ['Great buy zone', 1, 'zone'], rb: ['RSI bullish divergence', 1, 'div'], hb: ['RSI hidden bullish divergence', 1, 'div'], rs: ['RSI bearish divergence', -1, 'div'], hs: ['RSI hidden bearish divergence', -1, 'div'], isell: ['Incredible sell zone', -1, 'sell'], gsell: ['Great sell zone', -1, 'sell'], death: ['Death cross', -1, 'cross'], golden: ['Golden cross', 1, 'cross'] };
function turns(v, lb, s) { const r = []; for (let i = lb; i < v.length - lb; i++) { let g = ok(v[i]); for (let j = i - lb; g && j <= i + lb; j++) if (j !== i && !(s * v[j] > s * v[i] || (v[j] === v[i] && j > i))) g = false; if (g) r.push(i); } return r; }
/* pairs of turning points 5 to 60 candles apart: price and indicator disagree */
function diverge(b, v, lb) { const o = [], L = turns(v, lb, 1), H = turns(v, lb, -1), go = (T, k, f) => { for (let i = 1; i < T.length; i++) { const x = T[i - 1], y = T[i]; if (y - x < 5 || y - x > 60) continue; const p = f(b[x][k], b[y][k]), q = f(v[x], v[y]); if (p && q && p !== q) o.push({ i: y + lb, a: x, b: y, k: k === 'l' ? (p < 0 ? 'rb' : 'hb') : (p > 0 ? 'rs' : 'hs') }); } }; go(L, 'l', (m, n) => Math.sign(n - m)); go(H, 'h', (m, n) => Math.sign(n - m)); return o.filter(d => d.i < b.length).sort((m, n) => m.i - n.i); }
function strat(bars, p, x = {}) {
  p = { ...sdef(), ...p }; const now = x.now || Date.now(), ms = x.ms || barMs(bars), live = bars.length && bars.at(-1).t + ms > now, b = live ? bars.slice(0, -1) : bars, n = b.length, f = B => { const c = B.map(q => q.c), R = rsi(c, 14); let pk = x.ath0 || 0; return { c, R, K: sma(stoch(R, R, R, 14), 3), M: INDBY.mfi.f(B, { n: 14 }).lines[0].v, s50: sma(c, 50), s200: sma(c, 200), pk: B.map(q => pk = Math.max(pk, q.h)) }; }, q = f(b);
  const zone = (z, i, r, s, m) => z.R[i] < r && z.K[i] < s && z.M[i] < m && z.c[i] <= z.pk[i] * (1 - p.ath / 100) && z.c[i] <= z.s200[i], top = (z, i, r, s, m) => z.R[i] > r && z.K[i] > s && z.M[i] > m;
  const great = [], incr = [], gs = [], is = []; for (let i = 0; i < n; i++) { great.push(zone(q, i, p.rb, p.sb, p.mb)); incr.push(zone(q, i, p.rb2, p.sb2, p.mb2)); gs.push(top(q, i, p.rs, p.ss, p.ms)); is.push(top(q, i, p.rs2, p.ss2, p.ms2)); }
  /* momentum vote: RSI, MFI, MACD and the moving average each have one vote. Buy when all four agree, sell when vx or fewer still do */
  const votes = z => { const m = macd(z.c, 12, 26, 9).m, a = sma(z.c, p.vm); return z.c.map((x, i) => ({ r: z.R[i] > p.vt, f: z.M[i] > p.vt, m: m[i] > 0, a: x > a[i], ma: a[i], md: m[i] })).map(o => ({ ...o, n: o.r + o.f + o.m + o.a })); };
  const V = votes(q), spans = [], tA = sma(q.c, 50), tB = sma(q.c, 150), go = i => p.tr ? tA[i] > tB[i] : V[i].n >= 4, off = i => p.tr ? tA[i] < tB[i] : V[i].n <= p.vx;
  const dR = diverge(b, q.R, p.lb), dM = diverge(b, macd(q.c, 12, 26, 9).m, p.lb), ev = [], last = {}; const once = (k, i) => { if (last[k] === undefined || i - last[k] > 10) ev.push({ i, t: b[i].t, k }); last[k] = i; };
  for (let i = 0; i < n; i++) { if (incr[i]) { once('incr', i); last.great = i; } else if (great[i]) once('great', i); if (is[i]) { once('isell', i); last.gsell = i; } else if (gs[i]) once('gsell', i); if (i && ok(q.s200[i - 1])) { if (q.s50[i] < q.s200[i] && q.s50[i - 1] >= q.s200[i - 1] && q.c[i] < q.s200[i]) ev.push({ i, t: b[i].t, k: 'death' }); if (q.s50[i] > q.s200[i] && q.s50[i - 1] <= q.s200[i - 1]) ev.push({ i, t: b[i].t, k: 'golden' }); } }
  /* buys at the next open. A stop is checked against every later low. After a stop, wait for the votes to reset before buying again */
  let pos = null; { let armed = true; for (let i = p.tr ? 149 : Math.max(50, p.vm); i < n; i++) { if (pos && p.sl > 0 && i > pos.i && b[i].l <= pos.stop) { spans.push([pos.i, i, 0, pos.stop]); ev.push({ i, t: b[i].t, k: 'stop' }); pos = null; armed = false; } if (off(i)) armed = true; if (!pos && armed && go(i)) { const e = bars[i + 1]?.o ?? b[i].c; pos = { i, e, stop: e * (1 - (p.sl || 0) / 100) }; ev.push({ i, t: b[i].t, k: 'buy' }); } else if (pos && off(i)) { spans.push([pos.i, i, 0, pos.stop]); pos = null; ev.push({ i, t: b[i].t, k: 'sell' }); } } if (pos) spans.push([pos.i, n - 1, 1, pos.stop]); }
  const hit = !!(pos && p.sl > 0 && live && bars.at(-1).l <= pos.stop);
  dR.forEach(d => ev.push({ i: d.i, t: b[d.i].t, k: d.k, a: d.a, b: d.b })); ev.sort((m, o) => m.i - o.i);
  const z = f(bars), i = bars.length - 1, today = i < 0 ? null : { v: votes(z)[i], tA: sma(z.c, 50)[i], tB: sma(z.c, 150)[i], rsi: z.R[i], stoch: z.K[i], mfi: z.M[i], off: 100 * (1 - z.c[i] / z.pk[i]), s200: z.s200[i], s50: z.s50[i], c: z.c[i], great: zone(z, i, p.rb, p.sb, p.mb), incr: zone(z, i, p.rb2, p.sb2, p.mb2) };
  return { b, q, ev, V, tA, tB, off, spans, pos, hit, dR, dM, great, incr, gs, is, today, p };
}
/* Buy the next candle's open, sell the next candle's open, all in or all out. fee is each way. carry is a yearly holding cost, such as eToro's overnight fee.
   fresh: ignore a signal that was already on at the start, as notifications do */
function stratTest(r, rule, from, fee = .004, { carry = 0, fresh = 0 } = {}) {
  const b = r.b, n = b.length, mark = (D, ks) => { const o = new Array(n).fill(false); D.forEach(d => { if (ks.includes(d.k)) o[d.i] = true; }); return o; }, D = rule === 'macd' ? r.dM : r.dR, up = mark(D, ['rb', 'hb']), dn = mark(D, ['rs', 'hs']), trd = rule === 'trend', mo = trd || rule === 'vote' ? 1 : rule === 'fast' ? 2 : 0, E = i => trd ? r.tA[i] > r.tB[i] : mo ? r.V[i].n >= 4 : rule === 'note' ? r.great[i] : up[i] || (rule === 'mix' && r.great[i]), X = i => trd ? r.tA[i] < r.tB[i] : mo ? r.V[i].n <= mo : rule === 'note' ? r.gs[i] : dn[i];
  let s = b.findIndex(x => x.t >= from); if (s < 0) s = n; if (trd) s = Math.min(n, Math.max(s, 149)); let eq = 1, pk = 1, dd = 0, inn = 0, pos = null, hp = 0, hd = 0, armed = !fresh; const hc = (t0, t1) => 1 - carry * Math.max(0, t1 - t0) / (365 * DAY), tr = [], sl = mo ? (r.p.sl || 0) / 100 : 0;
  for (let i = s; i < n; i++) { if (pos && sl && b[i].l <= pos.stop) { const g = Math.min(b[i].o, pos.stop) * .998 * (1 - fee) / pos.p * hc(pos.t, b[i].t); tr.push({ a: pos.t, z: b[i].t, g: g - 1, st: 1, p: pos.p }); eq *= g; pos = null; armed = false; } if (mo && X(i)) armed = true; const v = pos ? eq * b[i].c / pos.p * hc(pos.t, b[i].t) : eq; pk = Math.max(pk, v); dd = Math.min(dd, v / pk - 1); hp = Math.max(hp, b[i].c); hd = Math.min(hd, b[i].c / hp - 1); if (pos) { inn++; pos.lo = Math.min(pos.lo, b[i].l); } if (i + 1 >= n) break; if (!pos && armed && E(i)) pos = { stop: b[i + 1].o * (1 - sl), p: b[i + 1].o * (1 + fee), t: b[i + 1].t, lo: b[i + 1].o }; else if (pos && X(i)) { const g = b[i + 1].o * (1 - fee) / pos.p * hc(pos.t, b[i + 1].t); tr.push({ a: pos.t, z: b[i + 1].t, g: g - 1, p: pos.p, lo: pos.lo / pos.p - 1 }); eq *= g; pos = null; } }
  let open = null; if (pos) { const g = b[n - 1].c * (1 - fee) / pos.p * hc(pos.t, b[n - 1].t); open = { a: pos.t, g: g - 1, p: pos.p, lo: pos.lo / pos.p - 1 }; eq *= g; }
  const W = tr.filter(t => t.g > 0), Z = tr.filter(t => t.g <= 0), av = a => a.length ? a.reduce((x, y) => x + y.g, 0) / a.length : NaN;
  return { aw: av(W), al: av(Z), stops: tr.filter(t => t.st).length, worst: Math.min(0, ...tr.map(t => t.g)), yr: tr.length / Math.max(.1, (n - s) / 365), ret: eq - 1, hold: s < n ? b[n - 1].c / b[s].o - 1 : NaN, dd, hdd: hd, tr, open, won: tr.filter(t => t.g > 0).length, inn: inn / Math.max(1, n - s), from: b[s]?.t };
}
/* several markets in one account: each buy gets an equal share of the account, for example a third each for three markets.
   M = [{b, X: stratTest result, carry}]. Starts when every market has enough history. */
function groupTest(M, from) {
  const N = M.length, t0 = Math.max(from, ...M.map(m => m.X.from || 0)), ev = [], days = new Set(), px_ = M.map(m => new Map(m.b.map(x => [x.t, x]))); M.forEach((m, j) => { m.b.forEach(x => x.t >= t0 && days.add(x.t)); m.X.tr.concat(m.X.open || []).forEach(t => { if (t.a >= t0) ev.push({ t: t.a, j, k: 1, tr: t }); if (t.a >= t0 && t.z) ev.push({ t: t.z, j, k: 0, tr: t }); }); });
  const D = [...days].sort((a, b) => a - b), pos = M.map(() => null), last = M.map(() => NaN), first = M.map(() => NaN); let cash = 1, pk = 1, dd = 0, hpk = 0, hdd = 0, e = 0, n = 0, won = 0, both = 0, v = 1, h = 1; ev.sort((a, b) => a.t - b.t || a.k - b.k);
  const val = j => pos[j] ? pos[j].s * last[j] / pos[j].tr.p * (1 - (M[j].carry || 0) * Math.max(0, pos[j].now - pos[j].tr.a) / (365 * DAY)) : 0;
  D.forEach(t => { while (e < ev.length && ev[e].t <= t) { const q = ev[e++]; if (q.k) { const eq = cash + M.reduce((s, _, j) => s + val(j), 0), s = Math.min(cash, eq / N); cash -= s; pos[q.j] = { s, tr: q.tr, now: t }; last[q.j] = px_[q.j].get(t)?.o ?? last[q.j]; } else if (pos[q.j]) { cash += pos[q.j].s * (1 + q.tr.g); pos[q.j] = null; n++; if (q.tr.g > 0) won++; } }
    M.forEach((_, j) => { const x = px_[j].get(t); if (x) { last[j] = x.c; if (!ok(first[j])) first[j] = x.o; if (pos[j]) pos[j].now = t; } }); v = cash + M.reduce((s, _, j) => s + val(j), 0); pk = Math.max(pk, v); dd = Math.min(dd, v / pk - 1); h = M.reduce((s, _, j) => s + (ok(first[j]) ? last[j] / first[j] : 1), 0) / N; hpk = Math.max(hpk, h); hdd = Math.min(hdd, h / hpk - 1); if (pos.filter(Boolean).length > 1) both++; });
  const yr = D.length ? (D.at(-1) - D[0]) / (365.25 * DAY) : 1; return { ret: v - 1, hold: h - 1, dd, hdd, n, won, yr: n / Math.max(.1, yr), from: D[0], both: both / Math.max(1, D.length), open: pos.filter(Boolean).length };
}
/* one trade in money. amt is what the person put in, lev its leverage, cost = {fee each way, carry a year}. Profit is after estimated costs */
function money(t, c, now) {
  const L = t.lev || 1, big = (t.amt || 0) * L, r = c / t.e, cost = t.cost || {}, fee = big * (cost.fee || 0), run = big * (cost.carry || 0) * Math.max(0, now - t.t) / (365 * DAY), calc = q => big * (q - 1) - fee - big * q * (cost.fee || 0) - run, pl = calc(r);
  return { pl, worth: (t.amt || 0) + pl, costs: fee + big * r * (cost.fee || 0) + run, g: t.amt ? pl / t.amt : r - 1, risk: t.stop > 0 ? calc(t.stop / t.e) : NaN };
}
/* what the strategy would have done with the same entry: leave at the first exit signal or stop touch */
function ruleExit(t, day, p, now) {
  const r = strat(day, { ...p, sl: 0 }, { now, ms: DAY }), b = r.b, k = t.k || 1, stop = (t.stop0 ?? t.stop ?? 0) / k; let j = 0, armed = false; while (j < b.length - 1 && b[j + 1].t + DAY <= t.t) j++;
  for (let i = j; i < b.length; i++) { if (stop > 0 && b[i].t >= t.t && b[i].l <= stop) return { x: Math.min(b[i].o, stop) * k, z: b[i].t, why: 'stop' }; if (!r.off(i)) armed = true; else if (armed && i > j) return { x: (day[i + 1]?.o ?? b[i].c) * k, z: b[i].t + DAY, why: 'signal' }; }
  return { x: (day.at(-1)?.c ?? t.e) * k, z: now, why: '' };
}
/* ---------- Price and line alerts, shared with the background check ---------- */
const lineAt = (l, t) => { const [p, q] = l.pts, f = q && q.t !== p.t ? (t - p.t) / (q.t - p.t) : 0; if (!q) return p.p; return l.log && p.p > 0 && q.p > 0 ? Math.exp(Math.log(p.p) + (Math.log(q.p) - Math.log(p.p)) * f) : p.p + (q.p - p.p) * f; };
const alertKey = a => ['alert', a.id, a.set || 0].join('|');
const bars_ = a => (a || []).map(k => Array.isArray(k) ? k[0] > 1e11 ? { t: k[0], o: +k[1], h: +k[2], l: +k[3], c: +k[4], v: +k[5] } : { t: k[0] * 1e3, o: +k[1], h: +k[2], l: +k[3], c: +k[4], v: +k[6] } : k);
/* a.side: which side of the level the price was on when the alert was set. It fires on the first later candle that reaches the other side */
function alertCheck(alerts, data) {
  const out = []; alerts.forEach((a, j) => { const b = bars_(data[j]); if (!b.length || !a.side) return; const lv = t => a.line ? lineAt(a.line, t) : a.p, hit = b.find(x => x.t >= a.set && ok(lv(x.t)) && (a.side > 0 ? x.l <= lv(x.t) : x.h >= lv(x.t))), z = b.at(-1), L = hit ? lv(hit.t) : lv(z.t); if (!hit && !(ok(L) && z.t + 9e5 > a.set && Math.sign(z.c - L) === -a.side)) return; out.push({ key: alertKey(a), title: 'Quadra alert', text: `${a.n} ${a.side > 0 ? 'fell' : 'rose'} to ${a.line ? 'your line at ' : ''}${+L.toPrecision(6)}. Price at this check: ${+z.c.toPrecision(6)}.` }); }); return out;
}
const snum = v => v >= 1000 ? Math.round(v).toLocaleString('en-GB') : +v.toPrecision(4);
const why = (r, i) => r.p.tr ? `The 50-day average (${snum(r.tA[i])}) is ${r.tA[i] > r.tB[i] ? 'above' : 'under'} the 150-day average (${snum(r.tB[i])}).` : `${r.V[i].n} of 4 momentum signals agree.`;
/* A trade the person has told us about: t = {e: price paid, t: time, stop, s: time the stop was last set}.
   The exit counts only after the rule has been "in" at some close since the trade began, so buying a dip is not told to sell at once. */
function tradeRead(t, day, hour, p, now, price) {
  const r = strat(day, { ...p, sl: 0 }, { now, ms: DAY }), n = r.b.length, i = n - 1; let j = 0; while (j < i && r.b[j + 1].t + DAY <= t.t) j++;
  let armed = false; for (let k = j; k < n; k++) if (!r.off(k)) armed = true;
  const from = Math.max(t.t, t.s || 0), k_ = t.k || 1, c = (price || hour.at(-1)?.c || day.at(-1)?.c) * k_, low = Math.min(c, k_ * Math.min(1e15, ...hour.filter(b => b.t >= from).map(b => b.l), ...day.filter(b => b.t >= from).map(b => b.l)));
  return { r, i, armed, exit: armed && i >= 0 && r.off(i), low, c, hit: t.stop > 0 && low <= t.stop, gain: c / t.e - 1, at: r.b[i]?.t };
}
const cash = (v, c = '$', sign) => !ok(v) ? '–' : `${v < 0 ? '−' : sign ? '+' : ''}${c}${Math.abs(v).toLocaleString('en-GB', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
const gainS = g => `${g >= 0 ? '+' : '−'}${Math.abs(g * 100).toFixed(1)}%`;
/* exit notices for open trades. Each repeats once a day until the person says they have sold */
function tradeCheck(cfg, data, now, test, price = {}) {
  const out = []; (cfg.trades || []).forEach((t, j) => { const d = data[j]; if (!d?.day?.length) return; const map = a => (a || []).map(k => Array.isArray(k) ? { t: k[0] * 1e3, o: +k[1], h: +k[2], l: +k[3], c: +k[4], v: +k[6] } : k), x = tradeRead(t, map(d.day), map(d.hour), { ...cfg.p, tr: t.tr, vx: t.vx ?? cfg.p?.vx ?? 1 }, now, price[t.id]), mine = `You bought at ${snum(t.e)}, so this trade is ${gainS(x.gain)} before fees at ${snum(x.c)}.${t.amt ? ` Profit or loss after costs: ${cash(money(t, x.c, now).pl, t.ccy, 1)} on ${cash(t.amt, t.ccy)}.` : ''}`, k = [t.id, 'trade', t.t];
    if (test) out.push({ key: 'ttest' + now + t.id, title: `${t.n}: watching your trade`, text: `Reading now: ${x.hit ? 'stop touched' : x.exit ? 'exit' : 'hold'}. ${why(x.r, x.i)} ${mine}` });
    else { if (x.hit) out.push({ key: [...k, 'stop', Math.floor(now / DAY)].join('|'), up: -1, title: `${t.n}: your stop was touched`, text: `The price reached ${snum(x.low)}. Your stop is ${snum(t.stop)}. ${mine} Check whether the stop order on your exchange filled.` }); if (x.exit) out.push({ key: [...k, 'exit', x.at].join('|'), up: -1, title: `${t.n}: exit signal`, text: `${why(x.r, x.i)} ${mine} The strategy would sell now. You decide. Tap I've sold in Quadra to stop these messages.` }); } });
  return out;
}
/* what to notify: signals from the last two closed candles that are new since notifications were switched on */
function bgCheck(cfg, data, now, test) {
  const out = []; (cfg.items || []).forEach((it, j) => { const d = data[j]; if (!d || !d.day?.length) return; const map = a => a.map(k => Array.isArray(k) ? { t: k[0] * 1e3, o: +k[1], h: +k[2], l: +k[3], c: +k[4], v: +k[6] } : k), D = map(d.day), W = map(d.week || []), a0 = Math.max(0, ...W.filter(w => w.t + 7 * DAY < D[0].t).map(w => w.h));
    const P = { ...cfg.p, sl: it.sl, tr: it.tr, vx: it.vx ?? cfg.p?.vx ?? 1 }, mine = (cfg.trades || []).some(t => t.id === it.id), sets = [['daily', strat(D, P, { ath0: a0, now, ms: DAY })]]; if (cfg.week && W.length) sets.push(['weekly', strat(W, P, { now, ms: 7 * DAY })]);
    sets.forEach(([tf, r]) => { const n = r.b.length, i = n - 1; if (test && tf === 'daily') { const q = r.q, hit = r.ev.filter(e => e.i === i && cfg.on[SIG[e.k][2]]); out.push({ key: 'test' + now, title: `${it.n}: strategy check works`, text: `${why(r, i)} ${hit.length ? 'Signal at the last daily close: ' + hit.map(e => SIG[e.k][0]).join(', ') : 'No signal at the last daily close'}. RSI ${q.R[i].toFixed(0)}, Stoch ${q.K[i].toFixed(0)}, MFI ${q.M[i].toFixed(0)}, ${(100 * (1 - q.c[i] / q.pk[i])).toFixed(0)}% below the peak.` }); return; }
      r.ev.forEach(e => { if (e.i < n - 2 || !cfg.on[SIG[e.k][2]] || e.t + (tf === 'daily' ? 1 : 7) * DAY < (cfg.since || 0)) return; const q = r.q; const mo = SIG[e.k][2] === 'mom'; if (mo && (mine || (it.tr && tf === 'weekly'))) return; out.push({ key: [it.id, tf, e.t, e.k].join('|'), up: SIG[e.k][1], title: `${it.n}: ${it.tr ? SIG[e.k][0].replace('Momentum', 'Trend') : SIG[e.k][0]}`, text: `${tf === 'daily' ? 'Daily' : 'Weekly'} close ${snum(q.c[e.i])}. ${mo ? why(r, e.i) + ' ' : ''}${e.k === 'buy' && it.sl > 0 ? `Stop loss idea: ${snum(q.c[e.i] * (1 - it.sl / 100))}, ${it.sl}% lower. ` : ''}RSI ${q.R[e.i].toFixed(0)}, Stoch ${q.K[e.i].toFixed(0)}, MFI ${ok(q.M[e.i]) ? q.M[e.i].toFixed(0) : 'n/a'}, ${(100 * (1 - q.c[e.i] / q.pk[e.i])).toFixed(0)}% below the peak, ${q.c[e.i] <= q.s200[e.i] ? 'under' : 'above'} the 200 average. Check the chart before you decide.` }); }); }); });
  return out;
}
