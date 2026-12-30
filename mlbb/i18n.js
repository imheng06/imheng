// All words on the page. {n} becomes hero names. good = helps you, bad = a risk for you.
(root => {
const T = {
en: {
  title: 'MLBB draft helper', other: 'ខ្មែរ', enemy: 'Enemy team', ally: 'My team', add: 'Add', adding: 'Adding here',
  undo: 'Undo', clear: 'Clear', search: 'Search hero', heroes: 'Heroes', all: 'All', none: 'No hero found.',
  roles: { T: 'Tank', F: 'Fighter', A: 'Assassin', M: 'Mage', K: 'Marksman', S: 'Support' },
  lanes: { E: 'EXP', J: 'Jungle', M: 'Mid', G: 'Gold', R: 'Roam' }, myLane: 'My lane', only: 'Only my heroes',
  best: 'Pick this', empty: 'Add at least one enemy hero to see picks.', noFav: 'No match. Star the heroes you play, or turn off “Only my heroes”.',
  weak: 'These are only the least bad options against this draft.',
  star: 'I play this hero', items: 'Items to consider for {n}', noItems: 'Nothing special. Use your normal build.',
  sample: 'Example draft. Press Clear to start yours.', more: 'Show more', full: 'This team is full. Tap a hero to remove it.', remove: 'Remove {n}',
  note: 'How to read this: the order comes from what each hero can do (dash, heal, burst and so on), not from win rates. Your skill on a hero matters more than a small counter. Hero list checked for patch {p}, season {s}.',
  team: { front: 'Your team needs a front line', cc: 'Your team needs crowd control', magic: 'Your team needs magic damage', physical: 'Your team needs physical damage' },
  good: {
    'antidash>dash': 'Stops the dashes of {n}', 'lock>dash': 'Can hold {n} before they escape', 'antiheal>heal': 'Cuts the healing of {n}',
    'pct>tank': 'Kills high-HP {n} faster', 'burst>squishy': 'Can kill {n} in one combo', 'dive>immobile': 'Reaches {n}, who cannot escape easily',
    'peel>dive': 'Protects your team when {n} jumps in', 'tank>burst': 'Survives the burst of {n}', 'thorns>basic': 'Hurts {n} when they attack',
    'block>basic': 'Blocks the shots of {n}', 'block>poke': 'Blocks long-range skills of {n}', 'reveal>stealth': 'Can find hidden {n}',
    'immune>cc': 'Can avoid the control of {n}', 'poke>immobile': 'Hits {n} from a safe distance', 'heal>poke': 'Heals back the poke of {n}' },
  bad: {
    'antidash>dash': '{n} can stop your dashes', 'lock>dash': '{n} can hold you', 'antiheal>heal': '{n} cuts your healing',
    'pct>tank': '{n} kills you fast even with high HP', 'burst>squishy': '{n} can kill you in one combo', 'dive>immobile': '{n} can jump on you',
    'peel>dive': '{n} makes it hard to jump in', 'tank>burst': '{n} survives your burst', 'thorns>basic': '{n} hurts you when you attack',
    'block>basic': '{n} blocks your shots', 'block>poke': '{n} blocks your skills', 'reveal>stealth': '{n} can find you',
    'immune>cc': '{n} can avoid your control', 'poke>immobile': '{n} hits you from far away', 'heal>poke': '{n} heals back your poke' },
  why: { heal: 'cuts healing', pen: 'breaks defense', hp: 'strong against high HP', basic: 'returns basic-attack damage', mburst: 'against magic burst',
    mdps: 'against repeated magic damage', pskill: 'against physical skills', pburst: 'blocks physical damage for a moment', freeze: 'freeze when they jump on you', cc: 'shorter control time' },
},
km: {
  title: 'ជំនួយជ្រើស Hero MLBB', other: 'English', enemy: 'ក្រុមសត្រូវ', ally: 'ក្រុមខ្ញុំ', add: 'បន្ថែម', adding: 'កំពុងបន្ថែមទីនេះ',
  undo: 'ត្រឡប់វិញ', clear: 'សម្អាត', search: 'ស្វែងរក hero', heroes: 'Hero', all: 'ទាំងអស់', none: 'រកមិនឃើញ hero ទេ។',
  roles: { T: 'Tank', F: 'Fighter', A: 'Assassin', M: 'Mage', K: 'Marksman', S: 'Support' },
  lanes: { E: 'EXP', J: 'Jungle', M: 'Mid', G: 'Gold', R: 'Roam' }, myLane: 'Lane របស់ខ្ញុំ', only: 'តែ hero ដែលខ្ញុំលេង',
  best: 'គួរជ្រើស', empty: 'សូមបន្ថែម hero សត្រូវយ៉ាងតិចមួយ ដើម្បីមើលការណែនាំ។', noFav: 'គ្មាន hero ត្រូវគ្នាទេ។ សូមចុចផ្កាយលើ hero ដែលអ្នកលេង ឬបិទ «តែ hero ដែលខ្ញុំលេង»។',
  weak: 'ទាំងនេះគ្រាន់តែជាជម្រើសដែលអន់តិចជាងគេ សម្រាប់ការប្រកួតនេះ។',
  star: 'ខ្ញុំលេង hero នេះ', items: 'Item គួរពិចារណាសម្រាប់ {n}', noItems: 'គ្មានអ្វីពិសេសទេ។ ប្រើ build ធម្មតារបស់អ្នក។',
  sample: 'នេះជាឧទាហរណ៍។ ចុច «សម្អាត» ដើម្បីចាប់ផ្តើមរបស់អ្នក។', more: 'បង្ហាញបន្ថែម', full: 'ក្រុមនេះពេញហើយ។ ចុចលើ hero ដើម្បីដកចេញ។', remove: 'ដក {n} ចេញ',
  note: 'របៀបអាន៖ លំដាប់នេះគិតពីសមត្ថភាពរបស់ hero (លោត បូមឈាម វាយផ្ទុះ ជាដើម) មិនមែនពីអត្រាឈ្នះទេ។ ជំនាញរបស់អ្នកលើ hero មួយ សំខាន់ជាងការទប់ទល់បន្តិចបន្តួច។ បញ្ជី hero ត្រូវបានពិនិត្យសម្រាប់ patch {p} រដូវកាលទី {s}។',
  team: { front: 'ក្រុមអ្នកខ្វះអ្នកឈរមុខ', cc: 'ក្រុមអ្នកខ្វះ hero ដែលអាចឃាត់សត្រូវ', magic: 'ក្រុមអ្នកខ្វះ magic damage', physical: 'ក្រុមអ្នកខ្វះ physical damage' },
  good: {
    'antidash>dash': 'បញ្ឈប់ការលោតរបស់ {n}', 'lock>dash': 'អាចចាប់ {n} ឱ្យជាប់ មុនពេលរត់គេច', 'antiheal>heal': 'កាត់បន្ថយការបូមឈាមរបស់ {n}',
    'pct>tank': 'សម្លាប់ {n} ដែលឈាមច្រើន បានលឿនជាង', 'burst>squishy': 'អាចសម្លាប់ {n} ក្នុងមួយ combo', 'dive>immobile': 'ចូលដល់ {n} ដែលពិបាករត់គេច',
    'peel>dive': 'ការពារក្រុម ពេល {n} លោតចូល', 'tank>burst': 'ធន់នឹងការវាយផ្ទុះរបស់ {n}', 'thorns>basic': 'ធ្វើឱ្យ {n} ឈឺ ពេលវាយមក',
    'block>basic': 'បិទគ្រាប់បាញ់របស់ {n}', 'block>poke': 'បិទ skill ពីចម្ងាយរបស់ {n}', 'reveal>stealth': 'អាចរក {n} ដែលបំបាំងកាយ',
    'immune>cc': 'អាចគេចពីការឃាត់របស់ {n}', 'poke>immobile': 'វាយ {n} ពីចម្ងាយដែលមានសុវត្ថិភាព', 'heal>poke': 'បូមឈាមវិញ ក្រោយ {n} វាយពីចម្ងាយ' },
  bad: {
    'antidash>dash': '{n} អាចបញ្ឈប់ការលោតរបស់អ្នក', 'lock>dash': '{n} អាចចាប់អ្នកឱ្យជាប់', 'antiheal>heal': '{n} កាត់បន្ថយការបូមឈាមរបស់អ្នក',
    'pct>tank': '{n} សម្លាប់អ្នកបានលឿន ទោះឈាមច្រើន', 'burst>squishy': '{n} អាចសម្លាប់អ្នកក្នុងមួយ combo', 'dive>immobile': '{n} អាចលោតចូលរកអ្នក',
    'peel>dive': '{n} ធ្វើឱ្យអ្នកពិបាកលោតចូល', 'tank>burst': '{n} ធន់នឹងការវាយផ្ទុះរបស់អ្នក', 'thorns>basic': '{n} ធ្វើឱ្យអ្នកឈឺ ពេលអ្នកវាយ',
    'block>basic': '{n} បិទគ្រាប់បាញ់របស់អ្នក', 'block>poke': '{n} បិទ skill របស់អ្នក', 'reveal>stealth': '{n} អាចរកអ្នកឃើញ',
    'immune>cc': '{n} អាចគេចពីការឃាត់របស់អ្នក', 'poke>immobile': '{n} វាយអ្នកពីចម្ងាយ', 'heal>poke': '{n} បូមឈាមវិញ ក្រោយអ្នកវាយ' },
  why: { heal: 'កាត់បន្ថយការបូមឈាម', pen: 'បំបែកការពារ', hp: 'ខ្លាំងលើ hero ឈាមច្រើន', basic: 'បកការវាយធម្មតាទៅវិញ', mburst: 'ទប់ magic ដែលវាយផ្ទុះ',
    mdps: 'ទប់ magic ដែលវាយបន្តបន្ទាប់', pskill: 'ទប់ skill physical', pburst: 'ទប់ physical damage មួយភ្លែត', freeze: 'បង្កកខ្លួន ពេលគេលោតចូល', cc: 'បន្ថយពេលជាប់ឃាត់' },
},
};
root.MLBB_TEXT = T;
if (typeof module !== 'undefined') module.exports = T;
})(globalThis);
