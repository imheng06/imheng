# Jarvis Note

A private notes app for Android 13 and newer, in English and Khmer, written in Kotlin with Jetpack Compose.
Notes stay on the phone and work without internet: no account, no ads, no tracking.

Two things are optional and off until you switch them on: a copy on a server of your own, and AI that can read the
notes you allow (inside the app, or through ChatGPT and Claude).

- [Features, what was tested and what was not](docs/FEATURES.md)
- [Build it, sign it, keep the key safe](docs/BUILD.md)
- [Cloud server, ChatGPT and Claude: set-up, limits and costs](docs/CLOUD.md)
- [Architecture](docs/ARCHITECTURE.md)
- [Backup file format](docs/BACKUP-FORMAT.md)
- [Compared with Apple Notes](docs/APPLE-NOTES.md)

Until version 1.0.1 the app was called MyNotes. Inside the code, in the app id, in the backup file and on the cloud server
the old name stays, so that updates, old backups and connections go on working.

## Install

1. Copy `Jarvis-Note-1.1.0.apk` to the phone and tap it in the file manager.
2. Android asks whether this app may install unknown apps: allow it for that file manager, then tap Install.
   You can turn the permission off again afterwards.
3. Open Jarvis Note. Once you have notes, make a first backup under Settings > Backup and restore.

## Update

Tap the new APK and then **Update**. Do not uninstall the old version: notes, settings, folders and the cloud sign-in
stay as they are, and nothing has to be restored. This works because every version has the same app id, the same signing key
and a higher version number. If Android offers **Install** instead of **Update**, or says that the app was not installed,
stop there and do not uninstall anything.

To move notes from another notes app: open the note there, tap Share, choose Jarvis Note, check the preview, Import.

The font is Kantumruy Pro, under the [SIL Open Font License](docs/FONT-LICENSE-OFL.txt).
