# DroidDrop

![DroidDrop: files and clipboard between Android and your Mac](.github/social-preview.png)

Android ↔ macOS file transfer and clipboard sync over the local network.

- Wire protocol: [`protocol/SPEC.md`](protocol/SPEC.md), conformance fixtures in [`protocol/fixtures/`](protocol/fixtures/)
- Design spec and milestone plans live in `docs/`, which is local only (git-ignored) and not part of the repo.

## Install

Download the Android `.apk` and the Mac `-macOS.dmg` from the [latest release](../../releases/latest).

**Mac**

1. Open the `.dmg` and drag `DroidDrop.app` to `Applications`.
2. Open it. The app is not notarized, so macOS says it cannot be verified and offers to move it to the Trash. Choose
   **Done**, then **Open Anyway** in System Settings › Privacy & Security. Or clear the quarantine flag from a terminal:
   `xattr -dr com.apple.quarantine /Applications/DroidDrop.app`
3. The first launch from `/Applications` turns on **Launch at Login**. Turn it off in the menu-bar menu if you don't
   want it; DroidDrop won't turn it back on.

**Android**

Install the `.apk` (allow installs from your browser or file manager when asked). If a debug build from
`scripts/dev-install.sh` is on the phone, uninstall it first (`adb uninstall dev.ivo.droiddrop`): it is signed with a
different key, so the release can't install over it.

## Updates

Both apps check GitHub Releases once a day and verify every update against an Ed25519-signed manifest and SHA-256
checksum before installing.

- **Mac:** Choose **Check for Updates…** in the menu bar (or **Update Available…** when prompted) to update and relaunch
  in place. Requires `DroidDrop.app` to live in a writable folder such as `/Applications`.
- **Android:** Tap **Update** on the banner or **App updates** under *This phone*. The first update asks to allow
  installing unknown apps for DroidDrop, and each update finishes with one Android confirmation tap.

## Layout

| Path | What |
|---|---|
| `protocol/` | Normative spec, fixtures, fixture generator |
| `macos/DroidDropKit/` | Swift package with all Mac-side logic (`swift test`) |
| `macos/DroidDrop/` | Menu-bar app shell (XcodeGen: `cd macos && xcodegen generate`) |
| `android/core/` | Pure Kotlin/JVM protocol logic (`./gradlew :core:test`) |
| `android/app/` | Android app |
| `android/devcli/` | JVM CLI client for exercising the Mac without a phone |
| `docs/` | Local only, git-ignored: design spec and milestone plans |
