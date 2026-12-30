# Building

Needs JDK 21 and the Android SDK (platform 36, build-tools 36.0.0). `local.properties` must contain `sdk.dir=…`.

```
./gradlew :app:testDebugUnitTest     # tests
./gradlew :app:assembleDebug         # app/build/outputs/apk/debug/app-debug.apk ("MyNotes" next to the real one)
./gradlew :app:assembleRelease       # app/build/outputs/apk/release/app-release.apk
./gradlew :app:testDebugUnitTest --tests '*ScreensTest' -Pshots.dir=/some/folder   # pictures of every screen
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

Raise `versionCode` and `versionName` in `app/build.gradle.kts`. If the database changes, raise its version in
`AppDatabase.kt` and add a migration; the schemas in `app/schemas` are the reference for testing it.
