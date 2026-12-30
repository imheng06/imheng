// Hero data. One hero per line: name | role | lanes | damage | traits
// role:   T tank, F fighter, A assassin, M mage, K marksman, S support
// lanes:  E exp, J jungle, M mid, G gold, R roam (main lane first)
// damage: P physical, M magic
// traits: what the hero HAS. engine.js decides what beats what.
//   dash antidash lock cc heal antiheal tank pct burst squishy immobile
//   dive peel block basic thorns poke stealth reveal immune
// To update after a patch: edit the line, then run `node --test`.
(root => {
const PATCH = { version: '2.2.38', season: 43, checked: '2026-12-30' };
const RAW = `
Akai|T|R,J|P|tank cc lock peel
Atlas|T|R|M|tank cc peel
Barats|T|J,E|P|tank cc heal lock
Baxia|T|R,J|M|tank antiheal dive
Belerick|T|R|M|tank cc thorns heal peel
Edith|T|R,E|M|tank cc
Franco|T|R|P|tank cc lock
Gatotkaca|T|R,E|M|tank cc thorns
Gloo|T|E,R|M|tank cc heal pct
Grock|T|R|P|tank cc
Hylos|T|R|M|tank cc heal
Johnson|T|R|M|tank cc dive
Khufra|T|R|P|tank cc antidash peel
Lolita|T|R|P|tank cc block peel
Minotaur|T|R|P|tank cc heal peel
Tigreal|T|R|P|tank cc peel
Uranus|T|E,R|M|tank heal
Aldous|F|E|P|basic burst dive immobile
Alpha|F|J,E|P|cc heal dive
Alucard|F|J,E|P|dash heal dive
Argus|F|E|P|basic heal immune
Arlott|F|E,R|P|dash cc heal dive
Aulus|F|J|P|basic heal immobile
Badang|F|E,R|P|cc burst immobile
Balmond|F|J|P|heal pct immobile
Bane|F|E,J|P|heal poke immobile
Chou|F|R,E|P|dash cc lock immune dive burst
Cici|F|E|P|dash heal pct
Dyrroth|F|E|P|burst heal dive
Fredrinn|F|J,E|P|tank cc
Freya|F|J,E|P|dash basic cc
Guinevere|F|J,E|M|dash cc burst dive
Hilda|F|R,E|P|tank heal pct
Jawhead|F|R,E|P|cc lock dive
Julian|F|E,J|M|dash cc heal
Khaleed|F|E,R|P|cc heal
Lapu-Lapu|F|E|P|burst heal
Leomord|F|J|P|dash basic
Lukas|F|E,J|P|dash heal cc
Martis|F|J,E|P|cc immune dive
Masha|F|E|P|basic pct heal
Minsitthar|F|R,E|P|cc antidash lock heal
Paquito|F|E,J|P|dash burst dive cc
Phoveus|F|E|M|antidash heal dive
Roger|F|J,G|P|basic dash squishy
Ruby|F|E,R|P|heal cc peel
Silvanna|F|E,R|M|lock cc basic
Sora|F|E,J|P|dash cc dive
Sun|F|E,J|P|basic heal pct
Terizla|F|E|P|tank cc immobile
Thamuz|F|E|P|heal basic
X.Borg|F|E|P|heal pct poke
Yin|F|J,E|P|dash lock burst
Yu Zhong|F|E|P|heal dive cc pct
Zilong|F|E,J|P|basic dive immune squishy
Aamon|A|J|M|stealth burst squishy
Benedetta|A|E,J|P|dash immune dive
Fanny|A|J|P|dash dive burst squishy
Gusion|A|J,M|M|dash dive burst squishy
Hanzo|A|J|P|dive burst squishy
Hayabusa|A|J|P|dash dive burst squishy
Helcurt|A|J,R|P|dash dive burst stealth squishy
Hirara|A|J|P|dash dive burst squishy
Joy|A|J,E|M|dash dive immune squishy
Karina|A|J|M|dive burst immune squishy
Lancelot|A|J|P|dash dive burst immune squishy
Ling|A|J|P|dash dive basic squishy
Natalia|A|R,J|P|stealth burst dive squishy
Nolan|A|J|P|dash burst squishy
Saber|A|J,R|P|lock burst dive squishy
Selena|A|R,M|M|cc poke burst reveal squishy
Suyou|A|J,E|P|dash dive burst cc
Yi Sun-shin|A|J|P|dash basic reveal squishy
Alice|M|E,M|M|heal dive cc
Aurora|M|M|M|cc burst immobile squishy
Cecilion|M|M,G|M|poke heal immobile squishy
Chang'e|M|M|M|poke squishy
Cyclops|M|M|M|lock poke squishy
Dori|M|M|M|cc poke squishy
Esmeralda|M|E,J|M|tank heal dive
Eudora|M|M|M|cc burst immobile squishy
Gord|M|M|M|cc poke pct immobile squishy
Harith|M|G,J|M|dash heal squishy
Harley|M|J,M|M|burst dash squishy
Kadita|M|M,R|M|cc burst dive immune
Kagura|M|M|M|cc burst poke squishy
Kimmy|K|G,M|M|basic poke squishy
Lunox|M|M|M|pct burst heal immune squishy
Luo Yi|M|M|M|cc poke immobile squishy
Lylia|M|M|M|poke burst squishy
Nana|M|M,R|M|cc peel immune squishy
Novaria|M|M|M|poke pct reveal squishy
Odette|M|M|M|cc burst immobile squishy
Pharsa|M|M|M|cc poke squishy
Vale|M|M|M|cc burst poke immobile squishy
Valentina|M|M|M|cc heal burst dash
Valir|M|M|M|cc peel poke pct squishy
Vexana|M|M|M|cc poke immobile squishy
Xavier|M|M|M|cc poke immobile squishy
Yve|M|M|M|cc poke immobile squishy
Zetian|M|M|M|cc burst poke squishy
Zhask|M|M|M|cc poke immobile squishy
Zhuxin|M|M|M|cc lock poke squishy
Beatrix|K|G|P|burst poke squishy
Brody|K|G|P|cc burst poke squishy
Bruno|K|G|P|basic burst squishy
Claude|K|G|P|dash basic squishy
Clint|K|G|P|poke burst squishy
Granger|K|G,J|P|burst poke squishy
Hanabi|K|G|P|basic cc immobile squishy
Irithel|K|G|P|basic squishy
Ixia|K|G|P|basic heal immobile squishy
Karrie|K|G|P|basic pct squishy
Layla|K|G|P|basic immobile squishy
Lesley|K|G|P|burst poke squishy
Melissa|K|G|P|basic peel squishy
Miya|K|G|P|basic immobile squishy
Moskov|K|G|P|basic cc squishy
Natan|K|G|M|basic squishy
Obsidia|K|G|P|basic pct immobile squishy
Popol and Kupa|K|G|P|basic cc reveal squishy
Wanwan|K|G|P|dash basic immune squishy
Angela|S|R|M|heal cc peel squishy
Carmilla|S|R|M|tank cc heal
Chip|S|R|M|tank cc
Diggie|S|R|M|cc peel immune reveal squishy
Estes|S|R|M|heal peel immobile squishy
Faramis|S|M,R|M|heal peel squishy
Floryn|S|R|M|heal cc peel immobile squishy
Kaja|S|R,E|M|lock cc
Kalea|S|R|M|cc heal dive tank
Marcel|S|R|M|cc peel
Mathilda|S|R|M|dash heal peel
Rafaela|S|R|M|heal cc reveal immobile squishy
`;
const HEROES = RAW.trim().split('\n').map(line => {
  const [name, role, lanes, dmg, traits] = line.split('|');
  return { name, role, lanes: lanes.split(','), dmg, traits: traits.split(' ') };
}).sort((a, b) => a.name.localeCompare(b.name));
const api = { PATCH, HEROES, byName: new Map(HEROES.map(h => [h.name, h])) };
root.MLBB_DATA = api;
if (typeof module !== 'undefined') module.exports = api;
})(globalThis);
