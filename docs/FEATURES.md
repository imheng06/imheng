# Features and test report, version 1.0.1

**New in 1.0.1**

- A folder that holds folders opens as a list of titles only: a small icon and one line for each folder and note, in order
  of their names and numbers. The button at the top changes between titles, list and grid; titles are remembered for each folder.
- Notes without an icon of their own get one from the words of their title in that list. The note itself is not changed.
- In the list view, subfolders stand one below the other with their number of notes, and can be folded away.
- Repaired: "Move up" could put folders in an unexpected order the first time. In the grid, letting go after holding a note
  could unselect it again.
- Clearer texts for the cloud set-up, for numbers of notes, and for which plans of ChatGPT and Claude can connect.
- The database has not changed.

Tested on 31 December 2026 in the cloud. Nobody has run this version on a Vivo V50 Lite yet: whatever only a real
phone can show is listed in part 5 and has to be checked there.

**Status words**

- *Automatic*: covered by tests that run by themselves.
- *Emulator*: used by hand in the release code on an emulated Android 16 phone (720 × 1600, English, partly Khmer).
- *Your phone*: works in tests as far as they reach, but needs real hardware or a real account to be sure.
- *Blocked*: Android or a provider does not allow it.
- *Not built*: missing.

## 1. Numbers

| | Run | Passed | Failed | Skipped |
|---|---|---|---|---|
| App tests (`./gradlew testDebugUnitTest`, with a real local server for the 18 tests of sync and the assistant) | 158 | 158 | 0 | 0 |
| Server tests (`cd cloud && npm test`) | 38 | 38 | 0 | 0 |
| **Together** | **196** | **196** | 0 | 0 |

Known critical errors in this version: none. The tests found real errors on the way; the important ones are in part 4.

## 2. Features

| Feature | Status | Remark |
|---|---|---|
| Write, styles, lists, checklists, sections, undo, find and replace | Automatic, emulator | Styles inside table cells are not built |
| Tables | Automatic, emulator | Up to 20 columns, 300 rows |
| Maths in notes | Automatic, emulator | Typed, not handwritten |
| Autosave, recovery after a crash | Automatic, emulator | Saved 0.4 s after typing stops and when leaving |
| Folders, folders in folders, Smart Folders, tags, pin, archive, bulk actions | Automatic, emulator | Folders are moved by menu, not by dragging |
| Trash for 30 days, Undo | Automatic, emulator | |
| Search in notes, tables, PDFs, Word, PowerPoint, Excel, text in pictures, transcripts; Khmer | Automatic, emulator | The result names the file that has the word |
| Photos, video, document scanner | Emulator with a drawn camera picture | Your phone: focus, light, flash |
| Text from pictures | Automatic, emulator | English 0–0.2 % wrong letters on clean pages; Khmer 3.5–8 %; slanted Khmer mostly wrong |
| Recording, pause, play, speed | Emulator, but without sound: its microphone is silent | Your phone |
| Speech to text, English | Measured with recordings; emulator with a sound file | 12.6 % wrong words in clear speech |
| Speech to text, Khmer | Measured with recordings | 15.1 % wrong letters in clear speech, numbers often missing. Needs a 293 MB download. Always check the text |
| Drawing, lasso, ruler, signature | Automatic, emulator | Your phone: how it feels under a finger |
| PDF: open, search, draw on, sign, share | Emulator | Turning, cropping and adding pages are not built |
| Private notes with their own password | Automatic, emulator | |
| Fingerprint, app lock | Automatic (rules only) | Your phone |
| Share out as text, Markdown, web page, PDF; print | Automatic, emulator up to Android's print page | Your phone: a real printer |
| Import by Share: text, formatted text, pictures, PDF, Word, sound, several files | Automatic, emulator | Your phone: what the Vivo Notes app really shares |
| Backup and restore, with or without password | Automatic | Choosing the file is part of Android. Your phone |
| Storage page, warning when space is low | Automatic, emulator | Nothing is ever deleted by itself, except Trash after 30 days |
| Widget, quick tile, app shortcuts, quick note | Shortcuts and quick note: emulator. Widget: automatic | Your phone: widget and tile in OriginOS |
| English and Khmer, light, dark, pure black, colours, letter size | Automatic, emulator | Income and expenses are always in English |
| Income and expenses | Automatic, emulator | See part 3 |
| Own cloud: sync, conflicts, second phone | Automatic and emulator, with the real server program running locally | 25 more checks passed on a real server at Cloudflare: account, sync, files, AI logins, undo, erase |
| ChatGPT and Claude: read, search, write, rights, held changes, activity, undo | Automatic; emulator with Claude Code as the client | Real ChatGPT and claude.ai: *not tested*, they need your accounts |
| Assistant in the app: ask your notes, picture to note, summary with next steps | Automatic; emulator with a stand-in for the AI | The real AI answered test questions in English and Khmer correctly, also through the server at Cloudflare, and read an English handwritten page. Khmer handwriting was not tested |

Compared with Apple Notes row by row, with everything that is missing: [APPLE-NOTES.md](APPLE-NOTES.md).

## 3. Income and expenses

Folders > Income and expenses. Income, expenses and transfers between accounts; totals by day, month and year; a chart,
categories, search, receipt photos, repeated entries, corrected balances, a table for Excel or Google Sheets.

- Transfers and corrections are neither income nor spending.
- Dollars and riel are never added together, unless you enter a rate of your own. Then the sum carries a "≈".
- It stays on the phone: nothing of it goes to your cloud, ChatGPT, Claude or the assistant. A test checks this.
  So **only a backup protects it**.
- Not built: budgets, instalments, a daily reminder.

## 4. Performance and security

### Measured

An emulator without hardware help is many times slower than a phone, and a computer's Java is faster than one. So
these numbers show that nothing grows out of hand. They are **not** the speed of the Vivo.

| What | Where | Result |
|---|---|---|
| List with 5,000 notes | computer | 181 ms |
| Search in 5,000 notes, rare / common word | computer | 89 / 81 ms |
| First upload of 5,000 notes, then one change | computer, local server | 4.3 s, then 24 ms |
| Server with 5,000 notes: search / list / add to a note | computer | 63 / 35 / 9 ms |
| Unlocking private notes (slow on purpose, against guessing) | computer | 317 ms |
| Cold start with 30 notes / 3,000 notes | emulator | 4.9–5.9 s / 6.4–7.1 s |
| Memory with 3,000 notes | emulator | 73 MB (101 MB after using speech to text) |
| One picture while scrolling 3,000 notes: the app's own work / drawing without a graphics chip | emulator | 28 ms / 76 ms (middle value) |
| Work in the background | emulator | none: no service, no wake lock, no alarm. With a cloud account: one sync every 6 hours and one after a change |

Battery was not measured: an emulator has none. The app has no service that stays running, except while you record.

### Found and repaired while testing

1. After locking a note, its old text could still be read in free parts of the database, in the sync memory and in
   preview pictures. Now nothing is left; a test searches the raw files for it.
2. The lock page could open by itself if the fingerprint sensor was not available. Now it asks for the password.
3. Titles of locked notes were still in the activity list. They are cleared.
4. Taking a receipt photo while the app was in Khmer wiped the amount typed before. Fixed, with a test.
5. "Cancel" while speech was being written down seemed to do nothing for some seconds. It reacts at once now.

### How it is protected

- Private notes and their files: AES-256-GCM. The key is made from your password (PBKDF2, 600,000 rounds) and
  is never stored readable. Fingerprint unlocking uses a key inside the phone's secure hardware.
- Private pages are black in screenshots and in the list of recent apps. They never reach an AI, and the cloud gets them
  only encrypted.
- The app contains no key, password or token, no advertising and no tracking. It contacts only the server you enter,
  and GitHub if you download the Khmer speech model.
- The cloud signs phones and AI apps in separately, stops guessing after a few tries, and can remove each of them.
- AI apps cannot delete for good. Large changes wait until you allow them on the phone.

**What it cannot do:** other notes are protected by the phone's own encryption and lock, not by a second password. Your
cloud server can read notes that are not private. A forgotten private password cannot be replaced by anyone.

## 5. Check these on your phone

Five to ten minutes, best before you move important notes:

1. Install, write a note, close the app from recent apps, open it again.
2. Settings: app lock with fingerprint; make one private note.
3. Record ten seconds with the screen off, then "Write down what was said".
4. Scan one page of paper.
5. Share one note from Vivo Notes to MyNotes.
6. Make a backup, and look whether the file is in the place you chose.
7. Widget on the home screen, quick tile.
8. Scroll fast and write for a while: is it smooth and does the phone stay cool?

If OriginOS stops sync or recording in the background: phone Settings > Battery > MyNotes > allow background use. The
name of this page can differ.

## 6. Not possible, or not built

| | |
|---|---|
| Blocked by Android | recording phone calls; staying alive if OriginOS stops the app; notes after uninstalling without a backup or cloud |
| Decided by OpenAI | whether your ChatGPT plan may use a connector of your own, see [CLOUD.md](CLOUD.md) |
| Not built | working on one note with other people, live transcript, links to sections, recognised dates and phone numbers in text, objects in pictures, page tools for PDFs, dragging folders, oldest first, handwritten maths, budgets |

Uninstalling the app deletes everything on the phone. Only a backup file somewhere else, or your cloud (without
income and expenses), brings it back.
