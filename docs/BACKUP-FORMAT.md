# Backup format, version 1

File name `Jarvis-Note-YYYY-MM-DD.mynotes` (before version 1.1.0: `MyNotes-YYYY-MM-DD.mynotes`; the contents are the same). Without a password it is an ordinary ZIP file (rename it to `.zip`).

| Entry, in this order | Content |
|---|---|
| `manifest.json` | `format` = `mynotes-backup`, `version`, `createdAt` (ms), `appVersion`, counts of `notes`, `folders`, `files`, `fileBytes`, `privateNotes`, `money`, and `vault` if there are private notes |
| `folders.json` | list of `id, parentId, name, color, pinned, aiHidden, rule, position, icon, createdAt, updatedAt`; `rule` holds the filters of a Smart Folder |
| `files/<attachment id>` | pictures, PDFs, recordings, drawings and other files, unchanged; those of private notes are encrypted |
| `notes.jsonl` | one JSON object per line: `id, folderId, title, doc, icon, pinned, archived, position, paper, createdAt, updatedAt, deletedAt, files[]`; private notes have `private`, `head` and `cipher` instead of title, icon and doc |
| `money.jsonl` | income and expenses, only in a backup of everything. First line: `names` (accounts and categories) and `repeats`; then one entry per line: `id, kind` (0 income, 1 expense, 2 transfer, 3 correction), `amount` in the smallest unit of `currency`, `category, account, toAccount, toAmount, toCurrency, day` (days since 1970-01-01), `minute, note, description, tags, photo, favorite, repeatId, createdAt, updatedAt` |
| `checksums.json` | SHA-256 of every entry above. It comes last: without it the file is incomplete |

A file in `files[]` has `id, name, mime, size, sha256, width, height, createdAt`, `ref` (how the text refers to it),
`parentId` (the `ref` of the file a drawing lies on), `text` (what was read or heard in it) and `extra` (for example
the length of a recording). `partial` in the manifest means that only some folders were chosen.

`doc` is itself JSON: `{"v":1,"b":[…]}` with one entry per line of the note:

- `t` kind: `p` text, `t` title, `h` heading, `sh` subheading, `m` monospaced, `q` quote, `ul` bullets, `ud` dashes,
  `ol` numbers, `cb` checklist, `hr` divider, `o` object. `c` ticked, `n` indentation, `a` alignment (`s`, `c`, `e`),
  `f` the section below is collapsed.
- `s` stretches of text: `x` the text, `b` bold, `i` italic, `u` underlined, `k` struck through, `g` highlight 1 to 5,
  `y` colour 1 to 6, `l` link (`note:<id>` for another note).
- `o` what an object shows: `f` the `ref` of a file, `t` a table (`r` rows, `w` widths), `g` equations of a graph, or
  `u` an address with `n` its name; `z` shown small.

Defaults are left out. Unknown fields are ignored. A file with a higher `version` is refused.

## With a password

`MYNOTES-ENC1`, two bytes length (big endian), a JSON header, then the ZIP above as an encrypted stream.

The header is `{vaultId, kdf, iterations, salt, sealed}`: `sealed` is a random 256-bit key encrypted with
AES-256-GCM (first 12 bytes are the nonce) under PBKDF2-HMAC-SHA256(password, salt, iterations). The stream
format (chunked AES-256-GCM that detects changed, moved and missing parts) is described in
`security/ChunkedCipher.kt`.

## Private notes

They stay encrypted with the password for private notes, also inside an unprotected backup. The manifest's
`vault` holds their key, sealed with that password in the same way as above.

## Restoring

Everything is read and checked first. The restore is one database transaction: if anything goes wrong,
nothing changes. If a note exists in a different version the user chooses: keep both, keep the phone's, or
use the backup's; in the last case the phone's version goes to Trash. Of an income or expense entry that
exists on both sides, the one that was changed last stays.
