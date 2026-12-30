# MLBB draft helper / ជំនួយជ្រើស Hero MLBB

Tap the enemy heroes, your team and your lane. It ranks heroes to pick, with reasons, risks and items.
Khmer and English, no login, no build step.

ចុចជ្រើស hero សត្រូវ ក្រុមរបស់អ្នក និង lane។ វានឹងណែនាំ hero ដែលគួរជ្រើស ព្រមទាំងហេតុផល ហានិភ័យ និង item។

**Run:** open `index.html` in a browser. **Test:** `cd mlbb && node --test`

| File | What it holds |
| --- | --- |
| `heroes.js` | 134 heroes, one line each. Edit this after a patch. |
| `engine.js` | The rules: which trait beats which, and items |
| `i18n.js` | All Khmer and English text |
| `app.js`, `index.html`, `style.css` | The page |

## Limits

- Picks come from hero traits and hand-set weights, not win rates.
- The traits were written by hand and are not official data. Correct a line when it does not match your games.
- Item names and effects can change with a patch. Check them in the game.

Fan project, not connected to Moonton.
