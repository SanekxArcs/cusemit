# Agent notes: Cusemit for Android

Kotlin, Jetpack Compose, one `app` module, in the `android/` folder of the cusemit repository (the rest of the repository is the web app). The user installs the app from this repository's GitHub Releases, and the app updates itself from them (About → Updates, `app/src/main/java/dev/od/cusemit/update/Updater.kt`).

## Build and test

Run from `android/`:

```sh
./gradlew testDebugUnitTest assembleDebug
```

On the owner's Windows machine `java` is not on PATH. Use Android Studio's JDK:

```sh
export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"
```

The first build downloads sherpa-onnx (49 MB) into `app/libs/`. The Convex URL for sync comes from `-PconvexUrl=…` or `VITE_CONVEX_URL` in the repository's `.env.local` / `.env`.

## Making a release

Do this whenever the user asks for an Android release ("make a release", "зроби реліз", "publish a new version", "bump the version"). Their request is the permission to commit, tag and push to `main`. Don't release on your own initiative.

1. **Pick the version.** Find the latest Android one with `git tag -l 'android-v*' --sort=-v:refname | head -1`, then raise it:
   - new feature: minor (`android-v1.2.0` → `android-v1.3.0`)
   - fixes only: patch (`android-v1.2.0` → `android-v1.2.1`)
   - use the exact version if the user named one.

   The tag must look like `android-vX.Y.Z` (three numbers). `app/build.gradle.kts` turns it into versionName `X.Y.Z` and versionCode `X*10000 + Y*100 + Z`. A tag in any other format falls back to the default version and Android will refuse the update. Tags without the `android-` prefix belong to the web app; the Android app ignores them.
2. **Update the defaults** for local builds in `app/build.gradle.kts`: the `?: <code>` and `?: "<name>"` fallbacks on `versionCode` / `versionName`, to the same version.
3. **Check:** run the tests and the debug build (above). Don't release if they fail; report the error instead.
4. **Commit** any uncommitted work the user wants in the release, plus the version bump, on `main`. Write the commit message in English, in plain language.
5. **Tag and push:**
   ```sh
   git tag android-vX.Y.Z
   git push origin main android-vX.Y.Z
   ```
6. **Wait for CI** (`.github/workflows/android.yml`, "Android APK"). Find the run started by the tag with `gh run list -w "Android APK" -L 3` and wait for it with `gh run watch <id> --exit-status`.
7. **Verify** the release has the APK:
   ```sh
   gh release view android-vX.Y.Z --json assets --jq '.assets[].name'   # cusemit.apk
   curl -s "https://api.github.com/repos/SanekxArcs/cusemit/releases?per_page=50" | grep '"tag_name": "android-v'
   ```
   The second command makes the same request without logging in that the app makes. It must list the new tag.
8. **Report** to the user: the version, the release link, and what changed. Tell them to update from About → Updates → Check for updates.

### If something goes wrong

- **CI passed but no release appeared:** the signing secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`) are missing. The workflow skips publishing a debug-signed APK on purpose. Tell the user; don't work around it.
- **The publish step failed with "CONVEX_URL secret is missing":** the `CONVEX_URL` secret is not set, and a release without it would have sync turned off. Tell the user.
- **CI failed:** read the log with `gh run view <id> --log-failed`, fix the problem, then move the tag to the fixed commit (`git tag -f android-vX.Y.Z && git push -f origin android-vX.Y.Z`). Only do this when no release was published for that tag. Otherwise use the next patch version.
- **The `curl` check returns 404:** the repository is private. The app can't see releases then. Tell the user; making it public is their decision.

## One-time setup (the user does this, not an agent)

1. Create the release key outside the repository and keep a backup:
   ```sh
   keytool -genkeypair -v -storetype PKCS12 -keystore cusemit-release.p12 -alias cusemit -keyalg RSA -keysize 4096 -validity 10000
   ```
2. Add repository secrets (Settings → Secrets and variables → Actions):
   - `KEYSTORE_BASE64`: `base64 -w0 cusemit-release.p12`
   - `KEYSTORE_PASSWORD`: the keystore password
   - `KEY_ALIAS`: `cusemit`
   - `CONVEX_URL`: the same value as `VITE_CONVEX_URL`
3. For signed local builds (optional), create `android/keystore.properties` (ignored by git):
   ```properties
   storeFile=C:/path/outside/the/repo/cusemit-release.p12
   storePassword=…
   keyAlias=cusemit
   ```
4. Phones that have an earlier debug-signed build must uninstall Cusemit once before installing the first release-signed APK. After that, updates install over the old version and keep settings.

## Don't

- Don't create, touch, regenerate or commit the release key or `keystore.properties`. Every release must be signed with the same key, or installed apps can never be updated again.
- Don't reuse or lower a version number, and don't delete published releases unless the user asks.
- Don't publish an APK built locally. Releases come only from CI.
