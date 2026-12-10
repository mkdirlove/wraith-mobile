<p align="center">
  <img src="assets/wraith-logo.png" width="150" alt="Wraith logo">
</p>

<h1 align="center">Wraith for Android</h1>

<p align="center">
  <b>Scan your Wi-Fi, inspect its devices, and cut selected ones off, from your phone.</b>
</p>

<p align="center">
  <img alt="Platform" src="https://img.shields.io/badge/platform-Android%208%2B-3ddc84?logo=android&logoColor=white">
  <img alt="Root" src="https://img.shields.io/badge/root-required-ff3e46">
  <img alt="Arch" src="https://img.shields.io/badge/arch-arm64%20%7C%20x86__64-555">
  <img alt="License" src="https://img.shields.io/badge/license-MIT-blue">
  <img alt="Version" src="https://img.shields.io/badge/version-0.1.0-ffb240">
</p>

> [!WARNING]
> **Use only on networks you own or have written permission to test.** Spoofing cuts devices off the network until you stop it. Using it on networks you don't control is illegal in most places.

---

## ✨ What it does

| | Feature | How |
| :-: | --- | --- |
| 🔍 | **Discover** | ARP-sweeps your local `/24` with a native helper running as root. |
| 🧭 | **Inspect** | TCP-scans a curated set of about 60 common ports on any device. No root needed for this step. |
| 🎯 | **Spoof** | Sends forged ARP replies to the devices you pick, at 1 to 60 packets per minute. |
| ♻️ | **Restore** | Stop, or close the app, and the real gateway MAC is sent to every target. |

## 📱 Highlights

- **Root-only by design.** On launch, Wraith asks your root manager (Magisk or KernelSU) for `su`. Without it, the app stays on a clear "Request root access" screen.
- **Select all.** One tap selects every target. The gateway and your phone are never included.
- **Live console.** A timestamped log of everything Wraith does, with a Clear button.
- **Built-in safeguards.** The gateway and your own device are protected in the app *and* in the native helper.
- **Dark, modern UI.** Material 3 theme, splash screen, and an About page.

## 🛡️ Safeguards

- The **gateway** and **this phone** can't be selected, and the helper refuses to spoof the gateway.
- Spoofing needs the **authorization checkbox** and a confirmation dialog that lists every target.
- Only subnets of **/24 or smaller** are scanned.
- Stop sends `SIGTERM` to the root helper, which sends the real gateway MAC to each target (10 rounds) before it exits.

## ⚙️ How it works

```
┌──────────────────────────┐        su -c        ┌──────────────────────────┐
│  Wraith app (Kotlin,     │ ──────────────────▶ │  wraith-arp (C, NDK)     │
│  Jetpack Compose)        │ ◀────── stdout ──── │  runs as root            │
│                          │                     │  scan · spoof · restore  │
│  UI, state, port scan    │                     │  raw AF_PACKET sockets   │
└──────────────────────────┘                     └──────────────────────────┘
```

- **Kotlin + Compose** for the UI and state. Port scanning is plain TCP connects, so it runs without root.
- **`wraith-arp`** is a small C program built with the Android NDK. It's packaged in the APK for arm64 and x86_64, copied to app storage, and run through `su`.

## 📋 Requirements

- A **rooted** Android device (Magisk or KernelSU), with Wraith granted root.
- **Android 8.0 (API 26)** or later, on **arm64** or **x86_64**.
- Connected to the network you want to test, with a default route.

## 📥 Install

**From a release (easiest):**

1. Download `wraith-0.1.0-debug.apk` from the [Releases](../../releases) page.
2. Install it, and open Wraith.
3. Approve the root prompt.

**With adb:**

```bash
adb install -r wraith-0.1.0-debug.apk
```

## 🚀 Usage

1. Open Wraith and approve root.
2. Check the header shows your interface, IP, gateway, and gateway MAC.
3. Tap **Scan**. Devices appear in the list.
4. Tick devices (or **Select all**). Tap **Ports** on any device to scan its services.
5. Tick **"I own this network or have written authorization to test it."**
6. Set the rate, tap **Start spoofing**, and confirm.
7. Tap **Stop and restore**, and wait for *Restored* in the console.

## 🔨 Build from source

You need JDK 17 or 21, the Android SDK (platform 35, build-tools 35), and **NDK 27** (`27.0.12077973`).

```bash
git clone https://github.com/mkdirlove/wraith-mobile.git
cd wraith-mobile

# local.properties (not committed):
#   sdk.dir=/path/to/Android/Sdk

./gradlew assembleDebug
```

The `buildHelpers` task compiles `helper/wraith-arp.c` for arm64-v8a and x86_64 into `app/src/main/assets/helpers/`. To use a different NDK, pass `-PndkDir=/path/to/ndk` or set `ANDROID_NDK_HOME`.

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## 🗂️ Project layout

```
wraith-mobile/
├── helper/wraith-arp.c               native ARP helper: scan, spoof, restore (runs as root)
├── app/
│   ├── build.gradle.kts              NDK build step, dependencies
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/wraith/app/
│       │   ├── MainActivity.kt       Compose UI, app state, splash screen
│       │   ├── Root.kt               su wrapper, helper install, LAN detection
│       │   ├── Scan.kt               ARP discovery and TCP port scan
│       │   ├── Spoofer.kt            runs the helper in spoof mode, stops it cleanly
│       │   └── About.kt              About page
│       └── res/                      logo, launcher icons, themes
├── assets/                           README images
└── gradle/, gradlew                  Gradle wrapper
```

## 🔧 Troubleshooting

| Symptom | Fix |
| --- | --- |
| **"Wraith only runs on rooted devices"** | Tap **Request root access** and approve the prompt in Magisk or KernelSU. |
| **"No default route found"** | Connect to Wi-Fi first, then tap **Refresh network**. |
| **Scan fails with a socket error** | Check that Wraith is granted root, and that your ROM allows raw sockets. |
| **Gateway MAC shows *unresolved*** | The gateway hasn't answered ARP yet. Scan again. Spoofing stays disabled until the MAC is known. |
| **Spoofing doesn't cut a device off** | Some devices re-resolve ARP quickly. Raise the rate, and check the console for errors. |

## ⚠️ Limitations

- **Root is mandatory.** Raw ARP packets need a root socket. Port scanning works without root, but the app as a whole requires it.
- **ARP only.** No DNS, TLS, or Wi-Fi attacks.
- **Local `/24` only.** Larger subnets aren't scanned.
- **Port scan is curated**, about 60 common ports, not a full range or nmap's top 100.
- **Tested on one device** (arm64, Magisk). Root managers and ROMs differ, so your results may vary.

## 🤝 Credits

- Scanning and spoofing logic is based on [KickThemOut](https://github.com/k4m4/kickthemout) by Nikolaos Kamarinakis and David Schütz (MIT).
- The desktop version of Wraith: [mkdirlove/wraith](https://github.com/mkdirlove/wraith).

## 📄 License

MIT. See [LICENSE](LICENSE).
