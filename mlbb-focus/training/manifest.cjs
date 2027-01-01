const fs=require('fs');const ls=(d,r)=>fs.readdirSync(d).filter(f=>f.endsWith('.glb')&&r.test(f)).map(f=>d+'/'+f);
const nf=n=>n.split(' ').map(x=>`nf/${x}.glb`).filter(f=>fs.existsSync(f)||console.log('missing',f));
const heroes=[...ls('nd/kaykit-adventurers',/./),...ls('nd/kaykit-skeletons',/mage|rogue|warrior|necro/),...nf('adventurer astronaut hooded_adventurer pirate rogue soldier worker ninja_brute goblin monarch zombie blob_ninja blob_wizard robot_gunner mech demon orc_brute fox'),...ls('nf',/mini_(fe)?male/)];
const minions=[...nf('goblin imp skeleton_grunt skeleton_crew zombie_grunt robot_walker mushroom_imp blob_orc armored_bee slime_green slime_spiky crab bee'),...ls('nd/kaykit-skeletons',/minion/),...ls('nf',/blocky_/)];
const monsters=[...nf('demon demon_blue dragon dragon_whelp wyvern yeti blob_yeti mushroom_king orc_brute trex triceratops dino raptor wolf stag crab slime_horned slime_pink ghost_skull robot_large alien_big'),...ls('nd/kaykit-skeletons',/golem/)];
const turrets=[...ls('nd/kaykit-hexagon',/building-(tower|watch)/),...nf('obelisk turret turret_double')];
const props=[...ls('nd/kaykit-forest',/^(tree|bush|rock|grass|hill-\d)/),...ls('nd/kenney-nature',/^(cliff|rock|stone|tree|plant|statue|stump|log|mushroom|flower|grass|path)/),...ls('nd/kaykit-dungeon',/^(wall|rubble|column|pillar)/)];
fs.writeFileSync('manifest.json',JSON.stringify({heroes,minions,monsters,turrets,props}));console.log(heroes.length,minions.length,monsters.length,turrets.length,props.length);
