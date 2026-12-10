# Wraith for Android (rooted devices only)

An Android port of the Wraith LAN tool: discover devices on your Wi-Fi, scan their ports, and ARP-spoof selected devices off the network until you stop.

> **Use only on networks you own or have written permission to test.** Spoofing cuts devices off the network until you stop it.

## Requirements

- An **arm64 or x86_64 Android device with root** (Magisk or KernelSU), with Wraith granted root. The app checks for root on launch and shows a blocking screen without it.
- Android 8.0 (API 26) or later.
- Connected to the network you want to test (Wi-Fi or Ethernet via adapter), with a default route.

Root is required because the ARP helper needs a raw `AF_PACKET` socket. Port scanning does not need root, but the app as a whole is gated on it.

## What it does

| Feature | How |
| --- | --- |
| Discovery | ARP-scans the local `/24` with a native helper running as root. |
| Port scan | TCP connect scan of a curated list of common ports (about 60). Not a full top-100 or full-range scan. |
| Spoofing | Sends forged ARP replies to selected devices at 1 to 60 packets/minute. |
| Restore | Stop (or closing the app) sends the real gateway MAC to every target. |

## Safeguards

- The **gateway** and **this phone** cannot be selected. The helper also refuses to spoof the gateway.
- Spoofing needs the authorization checkbox and a confirmation dialog listing the targets.
- Only subnets of `/24` or smaller are scanned.
- Stopping sends SIGTERM to the root helper, which restores ARP tables before exiting.

## Build

You need JDK 17 or 21, the Android SDK (platform 35, build-tools), and the **Android NDK 27** (`ndk;27.0.12077973`), used to build the ARP helper.

```bash

# local.properties (not committed):
#   sdk.dir=/path/to/Android/Sdk
./gradlew assembleDebug
```

The `buildHelpers` Gradle task compiles `helper/wraith-arp.c` for arm64-v8a and x86_64 into `app/src/main/assets/helpers/`. Point it at a different NDK with `-PndkDir=/path/to/ndk` or `ANDROID_NDK_HOME`.

Install with `adb install app/build/outputs/apk/debug/app-debug.apk`.

## Layout

```
./
├── helper/wraith-arp.c            native ARP helper (scan / spoof / restore), runs as root
├── app/src/main/java/com/wraith/app/
│   ├── Root.kt                    su wrapper, helper install, LAN detection
│   ├── Scan.kt                    ARP discovery and TCP port scan
│   ├── Spoofer.kt                 runs the helper in spoof mode, stops it cleanly
│   └── MainActivity.kt            Compose UI and app state
└── app/build.gradle.kts           includes the NDK build step
```

## Limitations

- Tested only by building the helper and checking its frames in a private network namespace on Linux. The app has not been run on a rooted device yet.
- Root managers differ in how they grant `su`. If the helper can't open its raw socket on your ROM, Wraith reports the error in the console.
- ARP spoofing only works on the local `/24`. Nothing here does DNS, TLS or Wi-Fi attacks.
- If the app process is killed without a chance to stop, targets keep the spoofed entries until their ARP cache expires.
