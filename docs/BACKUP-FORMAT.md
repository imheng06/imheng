# Backup format, version 1

File name `MyNotes-YYYY-MM-DD.mynotes`. Without a password it is an ordinary ZIP file (rename it to `.zip`).

| Entry, in this order | Content |
|---|---|
| `manifest.json` | `format` = `mynotes-backup`, `version`, `createdAt` (ms), `appVersion`, counts of `notes`, `folders`, `files`, `fileBytes`, `privateNotes`, and `vault` if there are private notes |
| `folders.json` | list of `id, parentId, name, color, pinned, aiHidden, createdAt, updatedAt` |
| `files/<attachment id>` | the pictures and PDFs, unchanged; those of private notes are encrypted |
| `notes.jsonl` | one JSON object per line: `id, folderId, title, doc, pinned, createdAt, updatedAt, deletedAt, files[]`; private notes have `private`, `head` and `cipher` instead of title and doc |
| `checksums.json` | SHA-256 of every entry above. It comes last: without it the file is incomplete |

`doc` is itself JSON: `{"v":1,"b":[{"t":"p|h|ul|ol|cb","c":true,"s":[{"x":"text","b":true,"i":true,"u":true}]}]}`.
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
use the backup's; in the last case the phone's version goes to Trash.
