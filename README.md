# BackLog

A fast, private todo app for macOS and Android. Your tasks live on your own devices and work offline. If you want them on more than one device, they sync end-to-end encrypted through a Cloudflare Worker that you deploy yourself, or through a Syncthing folder. There are no accounts and no server of mine.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/mac-dark.png">
  <img src="docs/images/mac-light.png" alt="The Mac app: a list of tasks, with one task's details on the right">
</picture>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/android-dark.png">
  <img src="docs/images/android-light.png" alt="The Android app: Home, Today with the day's events, and a list">
</picture>

## Features

- **Quick add** understands one line of text: `Call bank tomorrow 5pm !high +finance`. On the Mac it's one hotkey from any app; on Android it's a widget, a tile or a share.
- **Lists, sub-tasks and markdown notes**, with contexts (`@home`), your own fields (`ref:AC-12`) and your own statuses, such as Ongoing or Waiting.
- **Today and Planned**, a calendar, and your device's calendar events beside your tasks (read only, never stored or synced).
- **Reminders** with Complete and Snooze (on Android, full screen over the lock screen for the lists and tasks you choose), and **repeating tasks**: every weekday, every last Friday, or 3 days after it was last done.
- **Filters, sorting, search and undo.**
- **On the Mac:** a menu bar window, and a key for everything (⌘K finds the rest).
- **On Android:** home-screen widgets for a list, Today, the counts and quick add.
- **Your data is yours:** export everything as one JSON file, and import it back.

## Install

Download both apps from [Releases](https://github.com/Arkadipta/BackLog/releases). `SHA256SUMS` has their checksums: `shasum -a 256 -c SHA256SUMS`.

### Mac

Needs macOS 26 or later on Apple silicon.

1. Unzip `BackLog-<version>-mac.zip` and move BackLog to Applications.
2. Open it. macOS blocks it, because the app isn't notarised by Apple (that needs a paid developer account). Close the message.
3. Go to System Settings › Privacy & Security, scroll down to the message about BackLog, and click **Open Anyway**. You do this once per version.

If you'd rather not allow it, [build it yourself](#build-from-source).

### Android

Needs Android 12 or later.

1. Download `BackLog-<version>.apk` on the phone and open it.
2. Android asks you to allow installs from the app you downloaded it with. Allow it, then install.

Later versions install over the old one and keep your tasks.

## Quick add

| Type | To set | Examples |
| --- | --- | --- |
| `+list` | The list | `+work`, `+"Home admin"` |
| `@context` | A context; as many as you like | `@errands`, `@"Deep work"` |
| `key:value` | A field | `ref:AC-12` |
| `!`, `!!`, `!!!` | Low, medium or high priority | `!high` works too |
| A date | The due date | `today`, `fri`, `next mon`, `in 3 days`, `5 dec` |
| A time | The due time | `5pm`, `17:00`, `noon` |
| `every …` | A repeat | `every weekday`, `every month on 15`, `every 3 days after done` |
| `^…` | A reminder | `^30m` (before it's due), `^9am` |
| `// …` | Notes: everything after it | `Book flights // check the fare first` |

`5/12` is 5 December; Settings can make it May 12. To keep a word as plain text, put `\` before it, or press Backspace on its chip.

The Mac's hotkeys work in any app, and you can change them in Settings: ⌥⇧Space opens quick add and ⌥⇧T opens BackLog. In quick add, ⏎ saves, ⌥⏎ saves and stays open for the next task, and ⌘⏎ saves and opens the task.

## Sync

Sync is optional. Set it up on the Mac first, then pair your phone with a QR code. Pick one of two ways:

| | Cloudflare Worker | Syncthing folder |
| --- | --- | --- |
| You need | A free Cloudflare account, and Node 22 or later to deploy once | [Syncthing](https://syncthing.net) on every device. On Android that means a community version, as the official app was discontinued |
| Your tasks pass through | Your own Worker and database | Your own devices only |
| Changes arrive | Within a sync cycle, from anywhere | When Syncthing next connects the devices |

**With a Worker:** follow [worker/README.md](worker/README.md). Personal use stays well inside Cloudflare's free tier.

**With Syncthing:**
1. Share a folder between your devices in Syncthing.
2. On the Mac, go to Settings › Sync › Sync through a Syncthing folder › **Choose Folder…** and pick it. BackLog keeps its files in `backlog-sync` inside it.

**Then pair the phone, either way:**
1. On the Mac, in Settings › Sync, click **Show Code**.
2. On the phone, go to Settings › Sync with your Mac › **Scan the Mac's code**. With Syncthing, then choose the shared folder on the phone.

### What the encryption covers

The Mac makes a random secret, and the QR code carries it to your phone. **Anyone with that code can read your tasks, so show it only to your own devices.** The secret never goes to the Worker or into the Syncthing folder.

Two separate keys come from the secret. One is the password your devices show the Worker. The other encrypts every value (titles, notes, dates, everything you type) with AES-256-GCM before it leaves the device. The password can't be turned into the encryption key, so neither Cloudflare nor anyone with access to your Worker can read your tasks.

What they can see: how many items there are, which fields changed and when, and your devices' names.

If you lose the secret, nobody can recover what's on the Worker. Every device still has its own full copy.

## Build from source

You need a Mac with [Android Studio](https://developer.android.com/studio), which also brings the JDK. For the Mac app, you also need Xcode 27 and XcodeGen (`brew install xcodegen`).

```sh
git clone https://github.com/Arkadipta/BackLog.git && cd BackLog
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export ANDROID_HOME="$HOME/Library/Android/sdk"
printf 'sdk.dir=%s\n' "$ANDROID_HOME" > local.properties

# Android: androidApp/build/outputs/apk/debug/androidApp-debug.apk
./gradlew :androidApp:assembleDebug

# Mac: build/mac/Build/Products/Release/BackLog.app
cd macApp && xcodegen generate
xcodebuild -scheme BackLog -configuration Release -destination 'platform=macOS,arch=arm64' \
  -derivedDataPath ../build/mac CODE_SIGN_STYLE=Manual CODE_SIGN_IDENTITY=- DEVELOPMENT_TEAM= build
```

The last three settings sign the Mac app for this Mac only, without an Apple account. To use your own, set `DEVELOPMENT_TEAM` in `macApp/project.yml` and leave them out.

| Folder | What's in it |
| --- | --- |
| `shared/` | The core, in Kotlin Multiplatform: database, quick-add parser, repeats, reminders and sync |
| `macApp/` | The Mac app, in SwiftUI |
| `androidApp/` | The Android app, in Jetpack Compose |
| `worker/` | The sync Worker, in TypeScript. [API.md](worker/API.md) is its contract |
| `synctest/` | A command-line client that tests sync between simulated devices |
| `docs/` | The build plan, the decisions behind it, and the designs |

[CLAUDE.md](CLAUDE.md) has the test commands and notes on each part. [CHANGELOG.md](CHANGELOG.md) lists what's in each version.

## Licence

BackLog is under the [MIT License](LICENSE). The apps include other people's code under its own licences: see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md), or Open-source licences in either app's Settings.
