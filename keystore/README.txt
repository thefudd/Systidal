Put your Android debug signing key here as debug.keystore. Git ignores it: never commit it.

Android only lets an app be updated by a build signed with the same key. Copy the same key here on
each computer you build from, and every build updates Pulseline on your phone and keeps its data.
Without it, the build uses that computer's own debug key.

The build expects a standard Android debug key (password "android", alias "androiddebugkey").
Don't use it to publish the app on an app store. Keep a backup somewhere private.
