// The thinking part, with no page code: what beats what, and why.
(root => {
// [my trait, their trait, weight]. Read backwards, each rule is also a risk for me.
const RULES = [
  ['antidash', 'dash', 3], ['lock', 'dash', 2], ['antiheal', 'heal', 3],
  ['pct', 'tank', 2.5], ['burst', 'squishy', 1.5], ['dive', 'immobile', 2],
  ['peel', 'dive', 1.5], ['tank', 'burst', 1.5], ['thorns', 'basic', 2],
  ['block', 'basic', 1.5], ['block', 'poke', 1.5], ['reveal', 'stealth', 2.5],
  ['immune', 'cc', 1], ['poke', 'immobile', 1], ['heal', 'poke', 0.8],
];
// The 2nd, 3rd... enemy hit by the same rule matters less than the first.
const FADE = [1, .7, .5, .35, .25];
const has = (h, t) => h.traits.includes(t);
const sum = n => FADE.slice(0, n).reduce((a, b) => a + b, 0);

function compare(me, enemies) {
  const good = [], bad = [];
  for (const [a, b, w] of RULES) {
    const key = a + '>' + b;
    const wins = has(me, a) ? enemies.filter(e => has(e, b)) : [];
    const loses = has(me, b) ? enemies.filter(e => has(e, a)) : [];
    if (wins.length) good.push({ key, who: wins.map(e => e.name), points: w * sum(wins.length) });
    if (loses.length) bad.push({ key, who: loses.map(e => e.name), points: w * sum(loses.length) });
  }
  return { good, bad };
}

function teamNeeds(allies) {
  if (allies.length < 2) return [];
  const needs = [];
  if (!allies.some(h => has(h, 'tank'))) needs.push('front');
  if (!allies.some(h => has(h, 'cc'))) needs.push('cc');
  if (!allies.some(h => h.dmg === 'M')) needs.push('magic');
  if (!allies.some(h => h.dmg === 'P')) needs.push('physical');
  return needs;
}
const fills = { front: h => has(h, 'tank'), cc: h => has(h, 'cc'), magic: h => h.dmg === 'M', physical: h => h.dmg === 'P' };

function suggest({ heroes, enemies, allies = [], lane = '', favs = [], onlyFavs = false }) {
  const taken = new Set([...enemies, ...allies].map(h => h.name));
  const needs = teamNeeds(allies);
  return heroes
    .filter(h => !taken.has(h.name) && (!lane || h.lanes.includes(lane)) && (!onlyFavs || favs.includes(h.name)))
    .map(hero => {
      const { good, bad } = compare(hero, enemies);
      const team = needs.filter(n => fills[n](hero));
      const main = !lane || hero.lanes[0] === lane;
      const fav = favs.includes(hero.name);
      const add = xs => xs.reduce((s, x) => s + x.points, 0);
      const score = add(good) - add(bad) + team.length * 1.5 + (main ? .5 : 0) + (fav ? 1.5 : 0);
      const order = (x, y) => y.points - x.points;
      return { hero, score, fav, team, good: good.sort(order), bad: bad.sort(order) };
    })
    .sort((a, b) => b.score - a.score || a.hero.name.localeCompare(b.hero.name));
}

// Items worth considering for this hero against these enemies.
function items(me, enemies) {
  const n = t => enemies.filter(e => has(e, t)).map(e => e.name);
  const both = (d, t) => enemies.filter(e => e.dmg === d && has(e, t)).map(e => e.name);
  const front = has(me, 'tank'), out = [];
  const put = (item, why, who, min = 1) => { if (who.length >= min) out.push({ item, why, who }); };
  put(front ? 'Dominance Ice' : me.dmg === 'M' ? 'Glowing Wand' : 'Sea Halberd', 'heal', n('heal'));
  if (!front) {
    if (me.dmg === 'M') put('Divine Glaive', 'pen', n('tank'));
    else if (has(me, 'basic')) put('Demon Hunter Sword', 'hp', n('tank'));
    else put('Malefic Roar', 'pen', n('tank'));
  }
  if (front || me.role === 'F') {
    put('Blade Armor', 'basic', both('P', 'basic'));
    put("Athena's Shield", 'mburst', both('M', 'burst'));
    put('Radiant Armor', 'mdps', both('M', 'poke'));
    put('Antique Cuirass', 'pskill', enemies.filter(e => e.dmg === 'P' && !has(e, 'basic') && !has(e, 'tank')).map(e => e.name), 2);
  } else if (me.role === 'K') {
    put('Wind of Nature', 'pburst', enemies.filter(e => e.dmg === 'P' && (has(e, 'burst') || has(e, 'basic'))).map(e => e.name));
  } else put('Winter Crown', 'freeze', n('dive'));
  put('Tough Boots', 'cc', n('cc'), 3);
  return out;
}
const api = { RULES, compare, suggest, teamNeeds, items };
root.MLBB_ENGINE = api;
if (typeof module !== 'undefined') module.exports = api;
})(globalThis);
