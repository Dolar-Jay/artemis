# Android release installation and Play Protect

## What the reported screenshot means

Google Play Protect blocked installation with a sensitive-access warning. The screenshot is an
installation/security decision, not an Artemis crash or an LLM API failure. It does **not** reveal
the exact detection rule or prove which APK bytes/signing certificate were examined. We cannot
certify an APK as safe or guarantee acceptance from this screenshot.

This app declares an AccessibilityService that can read window content, perform gestures and,
with app controls/consent, capture screenshots. Those are powerful capabilities essential to its
current on-device automation. Microphone and notification permissions are also declared. The
release build keeps these capabilities transparent; it does not disguise them, claim to be a
screen-reader accessibility tool, or silently remove required features to evade a security check.

**A release APK and a trusted signing identity are necessary distribution hygiene, not a Play
Protect bypass.** A self-signed release certificate is not Google approval. Play Protect may still
block an owner-signed APK. Keep Play Protect enabled. Do not rename the package, remove declarations,
or use signing tricks just to evade the block. If a verified legitimate build is blocked, use the
review/appeal route provided by Google; do not presume that changing the APK type resolves it.

Official references for the owner:
- App signing: https://developer.android.com/studio/publish/app-signing
- Play Protect: https://support.google.com/googleplay/answer/2812853
- Accessibility API policy: https://support.google.com/googleplay/android-developer/answer/10964491

An AI automation app is not automatically eligible for Google Play distribution. Accessibility
policy, including restrictions on autonomous behavior, prominent disclosure/consent, privacy,
data safety and distribution eligibility, needs an independent review. A Play internal-testing
track can be useful if eligible, but is not a promise of approval or removal of this warning.

## What is implemented

- Non-debuggable `release` build; no debug-certificate fallback. Default version is **0.1.1 (2)**.
- Owner-provided persistent signing identity. No private signing key is generated/committed here.
- A separate manual **Android signed prerelease** workflow with an `android-release` environment.
- Release-unit tests, release lint and APK generation before distribution.
- `apksigner` verification against an owner-pinned SHA-256 certificate fingerprint, package/version/
  SDK checks, rejection of debug certificates and debuggable/test-only builds.
- APK SHA-256 and public build-info JSON containing the exact source revision and signer digest.
- Explicit opt-in publishing to a GitHub **prerelease**; never automatically marked production-ready.
- CI independently exercises real signing/verification with a **disposable CI-only identity**.
  That test key and its signed APK are not uploaded or published as an installer.

No owner-signed installer can be issued until the owner configures the private signing inputs.
Unsigned release output produced during ordinary CI is for build verification only and is not
uploaded as an installable release. A debug APK artifact is not the release installer.

## One-time owner signing setup

### Recommended: interactive local setup helper

The error listing all five inputs means the signing environment has not been populated. Rerunning
Actions alone cannot fix that. `RELEASE_KEYSTORE_BASE64` and `EXPECTED_CERT_SHA256` in the old log
are internal workflow aliases, **not** the GitHub setting names; use the names in the table below.
In particular the fingerprint must be a **variable** named `ANDROID_SIGNING_CERT_SHA256`.

On your own trusted computer, install Python 3.11+, a JDK (`keytool`) and GitHub CLI (`gh`). Sign in
locally with `gh auth login` using an account authorized to manage this repository's environment
secrets/variables. In GitHub Settings → Environments create `android-release` with appropriate
reviewers/branch restrictions first. The helper does not create or weaken environment protections.

For a **first release only**, create a private directory outside the checkout and run from the
repository root (example for a Unix-like shell):

```sh
mkdir -m 700 -p "$HOME/.artemis-signing"
python apps/android_voice/tools/setup_release_signing.py --repo Dolar-Jay/artemis \
  --keystore "$HOME/.artemis-signing/artemis-release.p12" --create
```

The helper asks you to confirm the repository and prompts for a new password privately (at least
12 characters). It creates a persistent PKCS12 key, verifies private-key access, computes the public
fingerprint and sets all four secrets plus the certificate variable through your local `gh` login.
It never puts the passwords/keystore in command-line arguments or prints them. On Windows use a
private directory in your user profile and the corresponding quoted path instead of `$HOME`.

**Already have a key?** Omit `--create`, supply its existing path and `--alias` if needed. Do not
create a new key for an already distributed app. The helper refuses debug keys, overwriting a key,
rotation away from an existing pin, or overwriting unpinned existing signing secrets. If an upload
is interrupted, preserve the created key and rerun with that same path **without `--create`**. A
pin is written first so incomplete uploads can resume with the exact same identity. No release is
automatically dispatched, and no secrets are uploaded to any repository you did not confirm.

Back up the encrypted keystore and passwords independently. After successful setup, rerun the
failed signed-release job on the reviewed source branch. Keep private files/passwords out of chat.

### Manual setup alternative

Use your existing release identity if this application ID already has distributed releases.
Otherwise create a dedicated key on a trusted local computer, for example with Android Studio's
**Generate Signed Bundle / APK → APK → Create new**, or the JDK's `keytool`:

```sh
# Run on YOUR trusted computer, outside the Git checkout. Passwords are prompted, not passed in chat.
keytool -genkeypair -v -storetype PKCS12 -keystore /secure/path/artemis-release.p12 \
  -alias artemis-release -keyalg RSA -keysize 3072 -validity 10000 \
  -dname "CN=Artemis Voice Release"
```

Keep an encrypted, tested backup of the keystore, alias and password. Use a password manager.
Losing this identity can prevent updates to previously installed copies. Never commit it, upload
it in a PR/artifact/release, paste it into chat, or use a temporary CI identity for users. PKCS12
commonly uses the same key/store password; configure the actual password accepted by your store.

In repository **Settings → Environments**, create **android-release**. Add required reviewers and
restrict it to reviewed release branches. Configure these environment secrets:

| Secret | Value |
| --- | --- |
| `ANDROID_RELEASE_KEYSTORE_BASE64` | Base64 of the complete private keystore, one line with no surrounding whitespace. Base64 is encoding, **not encryption**. |
| `ANDROID_RELEASE_STORE_PASSWORD` | Keystore password. |
| `ANDROID_RELEASE_KEY_ALIAS` | Signing alias, for example `artemis-release`. |
| `ANDROID_RELEASE_KEY_PASSWORD` | Key password. |

Generate the base64 on the trusted machine into a private temporary file, paste it only into the
GitHub secret field, then securely remove the temporary file. Do not save it in this repository.
Use the GitHub web interface or authenticated `gh secret set --env android-release` on your own
computer; do not send credentials to the coding agent. This session's GitHub integration cannot
list/manage repository Actions secrets (permission error); it is not evidence that secrets exist.

Also set environment **variable** `ANDROID_SIGNING_CERT_SHA256` to your release certificate's
SHA-256 fingerprint (hex, with or without colons). This is a public pin, not a secret. Obtain it
independently from the original keystore, not from an untrusted downloaded APK:

```sh
keytool -list -v -alias artemis-release -keystore /secure/path/artemis-release.p12
```

Publish that fingerprint through an owner-controlled channel so installers can compare it.
Review the workflow/source before allowing a signing job. Restrict and protect release secrets.
The workflow restores the store in a private runner temporary file, disables Gradle cache for the
signing job and removes the store afterward. Logs/artifacts must never contain the private store.

## Build and publish

1. Review/merge the release workflow into the default branch so GitHub exposes manual dispatch.
   Select the intended reviewed source branch when running it. The signing workflow does not run
   on arbitrary pull requests or automatically sign every push.
2. Open **Actions → Android signed prerelease → Run workflow**.
3. Set the version name/code, using a **strictly increasing version code** for distributed updates.
   Defaults are `0.1.1` / `2`. Leave **publish** off for a private artifact-only verification run.
4. The job fails closed if signing inputs/fingerprint are missing or wrong, tests/lint fail,
   the APK is debug/test-only, or its version/application ID is wrong. Nothing unsigned is released.
5. After checks and owner review, run with **publish** enabled to create a GitHub prerelease named
   `android-v<version>`, targeting the exact selected source commit. Existing release names are not
   overwritten. Download `artemis-voice-<version>.apk`, its `.sha256`, `.build-info.json` and
   `INSTALLATION.md`. Private keys never belong in these files.

GitHub APK artifacts/prereleases are not Google Play signing/approval. For an eligible Play release,
prepare an AAB/Play App Signing flow separately and complete applicable policy review; this workflow
publishes a signed APK, not a Play Store listing.

### Local owner-signed build

Set `ANDROID_RELEASE_STORE_FILE`, `ANDROID_RELEASE_STORE_PASSWORD`, `ANDROID_RELEASE_KEY_ALIAS`
and `ANDROID_RELEASE_KEY_PASSWORD` only in a private local environment, then:

```sh
./gradlew --no-daemon --no-configuration-cache -PartemisRequireReleaseSigning=true \
  -PartemisVersionName=0.1.1 -PartemisVersionCode=2 \
  :app:testReleaseUnitTest :app:lintRelease :app:assembleRelease
python tools/verify_release_apk.py --apk app/build/outputs/apk/release/app-release.apk \
  --build-tools "$ANDROID_HOME/build-tools/35.0.0" --expected-cert-sha256 "$ANDROID_SIGNING_CERT_SHA256" \
  --version-code 2 --version-name 0.1.1 --commit "$(git rev-parse HEAD)"
```

## Before installation on the phone

- Confirm the APK source, checksum and independently published signer identity.
- Do not assume an existing debug installation can be updated by a release signer. Android rejects
  signature mismatches for the same application ID. Export any wanted local history first; removing
  the debug app deletes its app data. This is separate from a Play Protect installation block.
- Test on a disposable device/profile without sensitive accounts. Do not disable Play Protect.
  If the verified release is still blocked, stop and pursue the appropriate review/distribution path.
- Runtime behavior, OCR/gestures, accessibility/permission flows, model calls and Play Protect
  acceptance must still be checked on real devices. Native feature/performance parity and 99%
  accuracy are not established by packaging or signing.
