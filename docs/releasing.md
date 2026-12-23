# Making a release

Releases are signed. Updates only install if every version has the same key, so keep a backup of it. The key is never in this repository.

1. Raise `versionCode` and `versionName` in `app/build.gradle`.
2. Push a tag such as `v0.1.0`. The release workflow runs the tests, then builds and publishes the signed APK.

The workflow needs two repository secrets:

- `PLONK_KEYSTORE_BASE64`: the keystore file, base64 encoded
- `PLONK_KEYSTORE_PASSWORD`: its password

The key's alias is `plonk`. To build locally, set `PLONK_KEYSTORE` to the file's path and `PLONK_KEYSTORE_PASSWORD`, then run `./gradlew --no-configuration-cache assembleRelease`. Without that flag, Gradle may save the password in `.gradle`.
