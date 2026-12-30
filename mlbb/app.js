{
const { HEROES, PATCH, byName } = MLBB_DATA, { suggest, items } = MLBB_ENGINE;
const $ = id => document.getElementById(id), KEY = 'mlbb-draft-v1';
const esc = s => String(s).replace(/[&<>"']/g, c => `&#${c.charCodeAt(0)};`);
const STAR = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 3l2.7 5.8 6.3.8-4.6 4.3 1.2 6.3L12 17.1 6.4 20.2l1.2-6.3L3 9.6l6.3-.8z"/></svg>';
const LIMIT = { enemy: 5, ally: 4 };
let s = { lang: 'km', enemy: ['Fanny', 'Estes', 'Layla'], ally: ['Eudora'], side: 'enemy', lane: 'R', role: '', q: '', favs: [], only: false, sel: '', sample: true };
try { Object.assign(s, JSON.parse(localStorage.getItem(KEY)) || {}); } catch {}
// A hero renamed or removed in heroes.js must not break a saved draft.
for (const k of ['enemy', 'ally', 'favs']) s[k] = (Array.isArray(s[k]) ? s[k] : []).filter(n => byName.has(n));
if (!MLBB_TEXT[s.lang]) s.lang = 'km';
let past = [], shown = 6;
const save = () => { try { localStorage.setItem(KEY, JSON.stringify(s)); } catch {} };
const fill = (text, names) => text.replace('{n}', () => names.join(', '));
const chip = (v, label, on) => `<button data-v="${v}" aria-pressed="${on}">${label}</button>`;
const star = (n, t) => `<button class="star" data-star="${esc(n)}" aria-pressed="${s.favs.includes(n)}" aria-label="${esc(t.star + ': ' + n)}">${STAR}</button>`;

function draftChange(fn) {
  past.push(JSON.stringify([s.enemy, s.ally, s.sample]));
  fn(); s.sample = false; s.sel = ''; shown = 6; draw();
}
function drawGrid(t) {
  const q = s.q.toLowerCase().replace(/[^a-z]/g, ''), used = [...s.enemy, ...s.ally];
  $('grid').innerHTML = HEROES.filter(h => !used.includes(h.name) && (!s.role || h.role === s.role) && h.name.toLowerCase().replace(/[^a-z]/g, '').includes(q))
    .map(h => `<div class="hero"><button class="pick" data-hero="${esc(h.name)}">${esc(h.name)}</button>${star(h.name, t)}</div>`).join('') || `<p>${t.none}</p>`;
}
function draw() {
  const t = MLBB_TEXT[s.lang], top = $('grid').scrollTop;
  document.documentElement.lang = s.lang;
  $('title').textContent = t.title; $('lang').textContent = t.other;
  $('undo').textContent = t.undo; $('undo').disabled = !past.length; $('clear').textContent = t.clear;
  $('hHeroes').textContent = t.heroes; $('hBest').textContent = t.best;
  $('q').placeholder = t.search; $('q').setAttribute('aria-label', t.search);
  $('note').textContent = t.note.replace('{p}', PATCH.version).replace('{s}', PATCH.season);
  $('hint').textContent = s.sample ? t.sample : s[s.side].length >= LIMIT[s.side] ? t.full : '';
  $('board').innerHTML = ['enemy', 'ally'].map(side => `<div class="side ${side}"><h2>${t[side]}${s.side === side ? ` <small>${t.adding}</small>` : ''}</h2><div class="slots">${
    Array.from({ length: LIMIT[side] }, (_, i) => { const n = s[side][i];
      return n ? `<button class="slot full" data-out="${esc(n)}" data-side="${side}" aria-label="${esc(fill(t.remove, [n]))}">${esc(n)}</button>`
        : `<button class="slot${s.side === side && i === s[side].length ? ' on' : ''}" data-side="${side}">${t.add}</button>`; }).join('')}</div></div>`).join('');
  $('roles').innerHTML = chip('', t.all, !s.role) + Object.entries(t.roles).map(([k, v]) => chip(k, v, s.role === k)).join('');
  $('lanes').innerHTML = chip('', t.all, !s.lane) + Object.entries(t.lanes).map(([k, v]) => chip(k, v, s.lane === k)).join('') + chip('only', t.only, s.only);
  drawGrid(t); $('grid').scrollTop = top;

  const enemies = s.enemy.map(n => byName.get(n)), allies = s.ally.map(n => byName.get(n));
  $('build').innerHTML = '';
  if (!enemies.length) { $('list').innerHTML = `<p>${t.empty}</p>`; return save(); }
  const picks = suggest({ heroes: HEROES, enemies, allies, lane: s.lane, favs: s.favs, onlyFavs: s.only });
  if (!picks.length) { $('list').innerHTML = `<p>${t.noFav}</p>`; return save(); }
  const max = Math.max(1, picks[0].score), sel = picks.find(p => p.hero.name === s.sel) || picks[0];
  $('list').innerHTML = (picks[0].score <= 0 ? `<p>${t.weak}</p>` : '') + picks.slice(0, shown).map(p => `<div class="card${p === sel ? ' sel' : ''}"><div class="top">
    <button class="name" data-sel="${esc(p.hero.name)}" aria-pressed="${p === sel}">${esc(p.hero.name)}<small>${t.roles[p.hero.role]}</small></button>${star(p.hero.name, t)}</div>
    <div class="bar"><i style="width:${Math.max(3, p.score / max * 100)}%"></i></div><ul>${
    p.good.slice(0, 3).map(r => `<li class="g">${esc(fill(t.good[r.key], r.who))}</li>`).join('')}${
    p.team.map(k => `<li class="g">${t.team[k]}</li>`).join('')}${
    p.bad.slice(0, 2).map(r => `<li class="b">${esc(fill(t.bad[r.key], r.who))}</li>`).join('')}</ul></div>`).join('')
    + (picks.length > shown ? `<button id="more">${t.more}</button>` : '');
  const gear = items(sel.hero, enemies);
  $('build').innerHTML = `<h2>${esc(fill(t.items, [sel.hero.name]))}</h2>` + (gear.length ? `<ul>${gear.map(g => `<li><b>${g.item}</b>: ${t.why[g.why]}<small>${esc(g.who.join(', '))}</small></li>`).join('')}</ul>` : `<p>${t.noItems}</p>`);
  save();
}
document.addEventListener('click', e => {
  const b = e.target.closest('button'); if (!b) return;
  const d = b.dataset, box = b.parentElement.id;
  if (d.star) { s.favs = s.favs.includes(d.star) ? s.favs.filter(n => n !== d.star) : [...s.favs, d.star]; draw(); }
  else if (d.hero) { if (s[s.side].length < LIMIT[s.side]) { s.q = $('q').value = ''; draftChange(() => s[s.side].push(d.hero)); } else { s.sample = false; draw(); } }
  else if (d.out) draftChange(() => { s[d.side] = s[d.side].filter(n => n !== d.out); s.side = d.side; });
  else if (d.side) { s.side = d.side; draw(); }
  else if (d.sel) { s.sel = d.sel; draw(); }
  else if (box === 'roles') { s.role = d.v; draw(); }
  else if (box === 'lanes') { if (d.v === 'only') s.only = !s.only; else s.lane = d.v; s.sel = ''; shown = 6; draw(); }
  else if (b.id === 'more') { shown += 12; draw(); }
  else if (b.id === 'lang') { s.lang = s.lang === 'km' ? 'en' : 'km'; draw(); }
  else if (b.id === 'clear') draftChange(() => { s.enemy = []; s.ally = []; s.side = 'enemy'; });
  else if (b.id === 'undo' && past.length) { [s.enemy, s.ally, s.sample] = JSON.parse(past.pop()); s.sel = ''; draw(); }
});
$('q').value = s.q;
$('q').addEventListener('input', () => { s.q = $('q').value; drawGrid(MLBB_TEXT[s.lang]); save(); });
draw();
}
