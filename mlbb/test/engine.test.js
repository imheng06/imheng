const test = require('node:test'), assert = require('node:assert');
const { HEROES, byName } = require('../heroes.js');
const { RULES, suggest, items, teamNeeds } = require('../engine.js');
const T = require('../i18n.js');
const H = (...n) => n.map(x => byName.get(x) || assert.fail('unknown ' + x));
const top = (o, n = 5) => suggest({ heroes: HEROES, ...o }).slice(0, n).map(p => p.hero.name);

test('hero data is complete and valid', () => {
  assert.equal(HEROES.length, 134); // Dori is hero 134 (season 43)
  assert.equal(byName.size, 134);
  const known = new Set('dash antidash lock cc heal antiheal tank pct burst squishy immobile dive peel block basic thorns poke stealth reveal immune'.split(' '));
  for (const h of HEROES) {
    assert.match(h.role, /^[TFAMKS]$/, h.name); assert.match(h.dmg, /^[PM]$/, h.name);
    assert.ok(h.lanes.length && h.lanes.every(l => 'EJMGR'.includes(l)), h.name);
    assert.ok(h.traits.every(t => known.has(t)), h.name);
  }
  for (const l of 'EJMGR') assert.ok(HEROES.filter(h => h.lanes.includes(l)).length >= 10, l);
});
test('Khmer and English have the same texts, and every rule has both', () => {
  const keys = o => Object.entries(o).flatMap(([k, v]) => typeof v === 'object' ? keys(v).map(x => k + '.' + x) : [k]).sort();
  assert.deepEqual(keys(T.km), keys(T.en));
  for (const [a, b] of RULES) for (const g of ['good', 'bad']) assert.ok(T.en[g][`${a}>${b}`].includes('{n}'));
});
test('dash team brings out anti-dash heroes', () => {
  assert.ok(top({ enemies: H('Fanny', 'Ling', 'Lancelot'), lane: 'R' }, 3).some(n => ['Khufra', 'Minsitthar'].includes(n)));
  assert.equal(top({ enemies: H('Hirara', 'Sora', 'Wanwan'), lane: 'E' }, 2).includes('Phoveus'), true);
});
test('healing team brings out Baxia; tanks bring out Karrie', () => {
  assert.ok(top({ enemies: H('Estes', 'Uranus', 'Yu Zhong'), lane: 'R' }, 3).includes('Baxia'));
  assert.ok(top({ enemies: H('Tigreal', 'Uranus', 'Hylos'), lane: 'G' }, 3).includes('Karrie'));
});
test('never suggests a taken hero, and respects lane and favourites', () => {
  const enemies = H('Fanny'), allies = H('Khufra');
  const all = suggest({ heroes: HEROES, enemies, allies, lane: 'R', favs: ['Tigreal', 'Layla'] });
  assert.ok(!all.some(p => ['Fanny', 'Khufra'].includes(p.hero.name)));
  assert.ok(all.every(p => p.hero.lanes.includes('R')));
  assert.deepEqual(top({ enemies, lane: 'R', favs: ['Tigreal', 'Layla'], onlyFavs: true }), ['Tigreal']);
});
test('team needs and items', () => {
  assert.deepEqual(teamNeeds(H('Layla', 'Fanny')), ['front', 'cc', 'magic']);
  const gear = (me, ...e) => items(...H(me), H(...e)).map(g => g.item);
  assert.ok(gear('Lesley', 'Estes').includes('Sea Halberd'));
  assert.ok(gear('Eudora', 'Estes').includes('Glowing Wand'));
  assert.ok(gear('Tigreal', 'Estes').includes('Dominance Ice'));
  assert.ok(gear('Karrie', 'Uranus').includes('Demon Hunter Sword'));
});
