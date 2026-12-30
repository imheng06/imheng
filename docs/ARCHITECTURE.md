# MyNotes – architecture

One Android module, one activity, plus a small share-target activity. Dependencies point one way only:

```
ui/ (Compose screens + ViewModels)
  -> data/ (NoteRepository, FolderRepository, SettingsStore)   single source of truth
       -> data/db (Room)      -> files/ (AttachmentStore)      -> security/ (Vault)
backup/   importer/   ai/     features that only talk to the repositories
domain/   RichDoc, Markdown, SearchText – pure Kotlin, no Android classes
```

`AppContainer` wires everything by hand. The graph is about ten objects, so a DI framework would add build
time and generated code without solving a problem.

## Key decisions

| Topic | Decision | Why |
|---|---|---|
| Android version | minSdk 33 (Android 13), target 36 (Android 16) | Lets the app use the system BiometricPrompt and per-app language directly, with no compatibility libraries |
| Rich text | One native `EditText` with spans, stored as versioned JSON (`RichDoc`) | Best keyboard, selection and Khmer support; block editors break selection across paragraphs |
| Search | Substring scan over a normalised `searchText` column | Khmer is written without spaces, so SQLite's word-based FTS cannot find words inside a sentence. Zero-width spaces are removed before matching |
| Font | Kantumruy Pro, bundled | One family designed for both Khmer and Latin; does not depend on the phone's fonts |
| Autosave | 400 ms debounce, plus immediate flush when the screen stops | A crash can lose at most the last fraction of a second |
| Edit conflicts | Every note has a `rev`. If something else changed the note, that version is kept as a separate copy | Nothing is silently overwritten |
| Trash expiry | Checked when the app starts | No background job, no battery cost |

## Database (Room, version 1, schema exported to `app/schemas`)

- `folders` – id, parentId, name, color, pinned, aiHidden, createdAt, updatedAt
- `notes` – id, folderId, title, doc (JSON), plainText, searchText, preview, checklist counts, pinned, isPrivate, cipher, createdAt, updatedAt, deletedAt, rev
- `attachments` – id, noteId, name, mime, size, sha256, width, height, isPrivate, meta (encrypted name), createdAt
- `import_records` – content hash of each import, for duplicate warnings
- `ai_log` – what Claude did, with the data needed to undo it

IDs are UUIDs so that backups from different phones can be merged. Destructive migration is not enabled:
a future schema change without a migration fails in tests instead of deleting notes.

## Private notes

```
vault password --PBKDF2-HMAC-SHA256 (600,000 rounds)--> KEK --AES-256-GCM--> wrapped data key
fingerprint --Android Keystore key (user authentication required)---------> wrapped data key (optional)
data key --AES-256-GCM--> title, text, attachment names, attachment files
```

- The data key is random and only in memory while private notes are unlocked.
- The password copy exists because Android destroys fingerprint-bound keys when the screen lock is removed.
  Without it, that would permanently destroy the notes.
- There is no back door. Losing the password *and* the fingerprint key loses the private notes.
- App lock (fingerprint to open the app) is only a gate. It is described that way in the app.

## Navigation

Home → Folder → Editor → Image / PDF viewer; Home → Search; Home → Settings → Trash, Private notes, Backup,
Claude, Activity log, Privacy. The share target opens an import confirmation screen.

## Claude integration

See [CLAUDE-INTEGRATION.md](CLAUDE-INTEGRATION.md).
