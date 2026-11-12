# Verify your download

Every release is signed with the same key, and the APK on https://ee-android.pages.dev is byte for byte the file
attached to the matching [GitHub release](../../../releases).

## Same file as the release

```sh
curl -sL https://ee-android.pages.dev/EmpireEarth.apk | sha256sum
```

The result must equal the SHA-256 in the release notes and in the release's `EmpireEarth.apk.sha256`.

## Signed by this project

```sh
apksigner verify --print-certs EmpireEarth.apk     # Android SDK build-tools
```

```
Signer #1 certificate DN: CN=Empire Earth for Android
Signer #1 certificate SHA-256 digest: eead67031465898e861993a643de94622112c3e886d957bca3fd13fda42a17ed
```

Android also refuses to update an installed copy with an APK signed by a different key.

## Built from this source

Build the release's tag with `./gradlew :app:assembleRelease` (JDK 17, the Gradle wrapper pins every tool). The
unsigned contents match the release APK; only the signature block differs, because the signing key is not public.
To compare, unpack both APKs and diff everything except `META-INF/`.

## What the app downloads

On first start the app fetches `manifest.json` and three packs from https://ee-android.pages.dev/v1/. Each 24 MiB part
is checked against the SHA-256 in the manifest before it is used. The packs hold the runtime (Ubuntu arm64 userland,
Box64, Wine), a Wine prefix and the game files; [`tools/build_packs.py`](../tools/build_packs.py) builds them.
