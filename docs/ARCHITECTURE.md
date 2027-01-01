# Architecture

One Android module with one activity (plus small ones for sharing into the app and for quick notes), and an
optional server in `cloud/`. Dependencies in the app point one way:

```
ui/        Compose screens and their ViewModels; ui/theme/Glass.kt draws the glass, ui/common/Panes.kt has the glass controls
  data/    NoteRepository, FolderRepository, SettingsStore    the only way to the notes
    data/db   Room        data/files   AttachmentStore        security/   Vault
backup/  importer/  cloud/  media/  quick/     features that talk to the repositories
domain/    RichDoc, Markdown, SearchText, NoteMath, Ink, SmartRule, Tags     no screens, no database
```

`AppContainer` in `MyNotesApp.kt` wires everything by hand. The graph is small, so a framework for it would
add build time without solving a problem.

## Decisions

| Topic | Decision | Why |
|---|---|---|
| Main copy | The database on the phone. The cloud is an optional second copy | Works offline; nothing leaves the phone unasked |
| Android version | From Android 13, made for Android 16 | System fingerprint dialog and language setting without extra libraries |
| Text of a note | One native text field with styles, stored as JSON (`RichDoc`) | Best keyboard, selection and Khmer support. Editors made of separate blocks break selection across paragraphs |
| Pictures, tables, files in the text | One placeholder character on its own line, drawn as a card | They move, copy and undo like text |
| Search | Looks for the typed letters inside normalised text | Khmer has no spaces between words, so a word index does not find words in a sentence |
| Autosave | 0.4 seconds after typing stops, and at once when the screen is left | A crash costs at most the last moment |
| Two edits of one note | Every note has a revision number. A version that would be lost is kept as a separate note | Nothing is overwritten silently |
| Reading files | On the phone: Tesseract for pictures (English and Khmer), sherpa-onnx for speech, PDFBox for PDFs | Free, works offline, private |
| Recordings | AAC in a stream format that needs no closing | A crash or empty battery keeps what was recorded |

## Database (Room, version 1, exported to `app/schemas`)

`folders` (also Smart Folders, with their filters in `rule`), `notes`, `attachments`, `import_records`, `vault`,
`sync_dirty` and `sync_state`; for income and expenses `money_entries`, `money_names` (accounts and categories) and
`money_repeats`. IDs are random, so backups and phones can be merged.

- An attachment's `ref` is how the note's text refers to it. It stays the same when a note is copied, so text that
  is encrypted never has to be rewritten. A drawing on top of a PDF or picture is an attachment whose `parentId`
  is the `ref` of that file; the original is never changed.
- Text found in a file is kept with the attachment, at most 150,000 characters, because Android cannot read rows
  above 2 MB.
- Triggers note every change in `sync_dirty`. That way no code can forget to tell the cloud.
- Destructive migration is off: a change to the tables without a migration fails instead of deleting notes.

## Income and expenses

- Amounts are whole numbers of the smallest unit (cents, riel), never decimal fractions, so sums are exact.
- An entry has a calendar date, not a moment, so it stays on its day when the phone travels.
- Transfers between accounts and corrections of a balance count neither as income nor as expense.
- Currencies are never added together, except at a rate that the user enters. That sum is marked with "≈".
- What repeats is written on its day with an ID made from the series and the date, so it cannot be written twice.
- The three tables have no sync trigger, so nothing of them can reach the server or an AI. A test checks this.
- These pages are always in English (`InEnglish.kt`).

## Private notes

```
password --PBKDF2-HMAC-SHA256, 600,000 rounds--> key --AES-256-GCM--> locked data key
fingerprint --Android Keystore key-------------------------------------> locked data key (optional)
data key --AES-256-GCM--> title, text, names and contents of files
```

- The data key is random and only in memory while private notes are open.
- The copy with the password exists because Android destroys fingerprint keys when the screen lock is removed.
- There is no back door. Without the password and the fingerprint the notes are lost.
- Locking an existing note also overwrites the readable copies: free space of the database, its journal, the
  memory of the last sync and the previews.
- Private PDFs, sound and video are opened from memory, never from a readable temporary file.
- The app lock (fingerprint to open the app) is a gate, not encryption, and is described that way in the app.

## Sync

The server (`cloud/`) is one Cloudflare Worker with one SQLite database (a Durable Object). It stores items with a
version number: `f:` folders, `n:` notes, `a:` attachments, `v:` the locked data key.

1. The phone asks for everything after the last number it saw.
2. If an item also changed on the phone, both are compared with the version both started from. Changes to different
   paragraphs, tags or properties are joined. Changes to the same paragraph become a second note "title (2)".
3. Then the phone sends its changes with the version they are based on. The server refuses a change that is based
   on an old version, and the phone starts again at 1.

An edit wins over a deletion. Files are split in parts, named by their SHA-256 and checked on both sides, so a file
is sent once and a broken connection continues. While the app is open a WebSocket tells it about changes; otherwise
Android's job scheduler runs the sync when there is a connection.

## ChatGPT, Claude and the assistant

ChatGPT and Claude talk to the server, not to the phone, with the Model Context Protocol and OAuth 2.1. A tool's
change, its undo record and its line in the activity list are written in one transaction. Large changes are stored
as a request until the phone allows them. The questions inside the app run on the server too, because an AI key in
an app can be read by anybody who has the app. Set-up, limits and costs: [CLOUD.md](CLOUD.md).
