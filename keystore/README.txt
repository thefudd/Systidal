Signing keys live here. Git ignores them: never commit them, and keep backups somewhere private.

Debug key (everyday builds from Android Studio)
-----------------------------------------------
Put your Android debug signing key here as debug.keystore.

Android only lets an app be updated by a build signed with the same key. Copy the same key here on
each computer you build from, and every build updates Systidal on your phone and keeps its data.
Without it, the build uses that computer's own debug key.

The build expects a standard Android debug key (password "android", alias "androiddebugkey").
Don't use it to publish the app.

Release key (published builds)
------------------------------
Published APKs and app bundles must be signed with your own release key. Put it here (for example
release.jks) with a file named release.properties next to it:

    storeFile=release.jks
    storePassword=...
    keyAlias=...
    keyPassword=...

Without release.properties, release builds come out unsigned, so nothing debug-signed can be
published by mistake.

Losing the release key means you can never publish an update to the same app again, so back up both
files somewhere safe and private (for example an encrypted drive or password manager).
