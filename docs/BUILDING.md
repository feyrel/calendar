# Build and test Feyrel Calendar

The app targets Android 15 (API 35) and runs on Android 8.0 (API 26) or newer. Run the commands below from the repository root. The first build downloads the Android SDK and Gradle dependencies.

## With Docker Compose

Install Docker with Compose v2. The builder image uses JDK 17. On Linux, match the container user to your account so the generated files remain writable.

```sh
HOST_UID=$(id -u) HOST_GID=$(id -g) docker compose build builder
docker compose run --rm builder ./gradlew :app:assembleDebug
```

The debug build uses the package name `org.feyrel.calendar.debug` and stores its data separately from the release app. With USB debugging enabled and one authorized device connected, use the Android platform tools on the host.

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -W -n org.feyrel.calendar.debug/org.feyrel.calendar.MainActivity
```

## Tests and lint

Start the local WebDAV fixture first. It uses disposable test credentials and binds to the host loopback interface. The integration test can skip if the server is unreachable. Check the WebDavIntegrationTest XML in `core-sync/build/test-results/test/` for zero skipped tests.

```sh
docker compose up -d --build webdav-test
docker compose run --rm builder ./gradlew :core-model:test :core-parser:test :core-crypto:test :core-sync:test --rerun :app:testDebugUnitTest :app:testReleaseUnitTest :app:lintDebug :app:lintRelease
docker compose stop webdav-test
```

For a quick parser check, run `docker compose run --rm builder ./gradlew :core-parser:test`. The app tests use Robolectric and need no emulator or phone.

## Release build

```sh
docker compose run --rm builder ./gradlew :app:assembleRelease
```

The unsigned, optimized APK is under `app/build/outputs/apk/release/`. It requires signing before installation. Only a build signed with the same release key can update an existing official installation. Keep your own signing material outside the checkout. The builder mounts the checkout as a writable volume.

## Without Docker

Use JDK 17 and Android SDK platform 35 with build tools 34.0.0 and 35.0.0. Set `ANDROID_HOME` or configure `sdk.dir` in an untracked `local.properties`. Run the same Gradle wrapper tasks without the Docker prefix. For local WebDAV tests, set `WEBDAV_TEST_URL=http://127.0.0.1:18080/dav`, `WEBDAV_TEST_USER=testuser` and `WEBDAV_TEST_PASS=testpass` in the test environment after starting the fixture.

## Dropbox for forks

The Gradle property `feyrelCalendar.dropboxAppKey` is a public OAuth client ID. Use your own app key for an independent distribution or leave it blank to prompt for a key. The redirect URIs are `feyrelcalendar://oauth/dropbox` and `feyrelcalendar-debug://oauth/dropbox`. Never bundle a Dropbox client secret.
