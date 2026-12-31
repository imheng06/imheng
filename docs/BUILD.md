# Building

Needs JDK 21 and the Android SDK (platform 36, build-tools 36.0.0). `local.properties` must contain `sdk.dir=…`.

```
tools/fetch-libs.sh                  # once: the speech library and the English speech model (about 160 MB)
./gradlew :app:testDebugUnitTest     # tests
./gradlew :app:assembleDebug         # app/build/outputs/apk/debug/app-debug.apk, installs next to the real one
./gradlew :app:assembleRelease       # app/build/outputs/apk/release/app-release.apk
./gradlew :app:testDebugUnitTest --tests '*ScreensTest' -Pshots.dir=/some/folder   # pictures of every screen
```

The release contains only the processor type of current phones (arm64). `assembleEmulator` makes the same app for
an emulator on a computer (x86_64).

The tests of sync and of the assistant need the server. Without `-Pcloud.url` they are skipped, not passed:

```
cd cloud && npm ci && npx wrangler dev --config test/wrangler.jsonc --port 8792 --var SETUP_CODE:test-setup-code-1234
./gradlew :app:testDebugUnitTest -Pcloud.url=http://127.0.0.1:8792      # in a second window
cd cloud && npm test                                                    # tests of the server; it starts its own
```

## Signing

The release build is signed if `keystore.properties` exists in the project folder:

```
storeFile=/path/to/mynotes-release.jks
storePassword=…
keyAlias=mynotes
keyPassword=…
```

This file and the key are ignored by git and must never be committed.

**Keep the key safe.** Android installs an update only if it is signed with the same key. If the key is lost,
a new version cannot replace the installed one: you would have to make a backup in the app, uninstall it,
install the new one and restore. If somebody else gets it, they can make an "update" your phone accepts.
Keep `mynotes-release.jks` in two places that are not this repository, and its password in a password manager.

## Next version

Raise `versionCode` and `versionName` in `app/build.gradle.kts`, never change `applicationId`, and sign with the same key, so
that the new version installs over the old one and keeps everything. Try it with `adb install -r` over the previous version.
If the database changes, raise its version in
`AppDatabase.kt` and add a migration; the schemas in `app/schemas` are the reference for testing it.

To go back to an older version, build its code with a higher `versionCode`: Android refuses a lower number over a higher
one, and uninstalling would delete the notes. That is why 1.0.0 now has the number 3: 1.0.1 (number 2) was taken back.
