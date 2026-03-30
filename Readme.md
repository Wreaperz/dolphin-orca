# Dolphin Orca

A fork of [Dolphin Emulator](https://github.com/dolphin-emu/dolphin) that makes Android NetPlay functional. Built for the [AYN Thor](https://www.ayn.hk) handheld, but should work on any Android device with a gamepad.

Dolphin has had netplay UI on Android for a while. The problem was that none of it worked end-to-end. Orca fixes the boot pipeline, controller assignment, save data handling, and network performance so two people can actually sit down and play NSMB Wii together.

---

## Known Issues

1. **Disconnecting freezes the other player.** Exiting emulation (menu or swipe-close) leaves the other player staring at a frozen screen. Force-close required. Clean multi-player shutdown is in progress.

2. **Lag varies by mode.** Direct IP on the same network performs well, especially with the WiFi low-latency lock enabled. Set the pad buffer slightly above the highest-ping player for best results. Traversal server has seen minimal testing and produced significant latency. Needs investigation.

3. **Local discovery doesn't work.** Wi-Fi Direct peer discovery has not detected another Thor. It has detected a Roku TV and a Samsung smart TV, which is not particularly useful. NSD-based discovery is planned as a replacement.

---

## What's New

### NetPlay Boot Pipeline

Dolphin's Android netplay would connect players to a lobby but fail to actually launch the game. The emulation thread received an empty `BootSessionData` instead of the one containing netplay settings (pad mappings, Wii sync data, session config). Orca stores the `BootSessionData` from the netplay client and passes it through a dedicated `RunNetPlay` JNI path so the game boots with the correct session context.

### Three Connection Modes

| Mode | How it works | Best for |
|---|---|---|
| **Direct IP** | Enter the host's IP and port. Host IP is auto-detected and displayed. | Same network, hotspot, or port-forwarded setups |
| **Traversal** | Uses Dolphin's traversal server for NAT hole-punching. Host gets a room code. | Playing over the internet |
| **Local** | Wi-Fi Direct discovery of nearby hosts. | Not much, currently (see Known Issues) |

### Auto Controller Mapping

On desktop Dolphin, the host manually assigns players to controller slots. On Android there was no assignment UI, so joining players had no controllers mapped.

Orca auto-assigns every connecting player to the next available GC pad and Wii Remote slot. The two maps are handled independently. Previously, a player could end up assigned to a GC pad but not a Wii Remote, which meant their controller silently did nothing in Wii games.

### Save Data Persistence

Vanilla Dolphin Android netplay boots into an empty temporary NAND and creates a fresh save file, overwriting whatever the host had. Orca passes `nullptr` for the host's sync filesystem so `InitializeWiiFileSystemContents` falls back to the configured NAND (where your real save lives).

### WiFi Low-Latency Lock

Android power-manages the WiFi radio by default, batching packets in ~100ms intervals. This is fine for most apps. It is not fine for netplay.

Orca acquires a `WIFI_MODE_FULL_LOW_LATENCY` lock when entering the netplay lobby, keeping the radio active. On a local hotspot connection, this dropped measured ping from ~130ms to under 10ms.

### Bundled Controller Profile

Ships with an "NSMB Odin Controller" Wiimote profile for New Super Mario Bros. Wii on AYN devices:

| Thor Button | Wii Remote | NSMB Action |
|---|---|---|
| A | 2 | Jump |
| B | 1 | Run / Fireball |
| L1 | A | Bubble |
| R1 | Shake | Spin jump |
| Left Stick | D-Pad | Move |
| Start / Select | + / - | Pause / Menu |

Sideways Wiimote mode is enabled. Load from Dolphin Settings > Controllers > Wii Remote 1 > Profile.

---

## Modified Files

All changes are in the Android frontend and its JNI bridge. No core emulation logic was modified.

**C++ (JNI)**
- `NetPlayAndroid.cpp` - Auto-assign pad/wiimote mapping, save data fix, debug logging
- `NetPlayAndroid.h` - Added game identifier and name fields for boot sequence
- `MainAndroid.cpp` - Added `RunNetPlay` JNI function with `BootSessionData` passthrough

**Kotlin**
- `EmulationFragment.kt` - Routes netplay sessions through `RunNetPlay`
- `EmulationActivity.kt` - Stops emulation on `onDestroy()` for save persistence
- `NativeLibrary.kt` - `RunNetPlay` native declaration
- `NetPlaySetupActivity.kt` - Three-mode connection UI
- `NetPlayLobbyActivity.kt` - WiFi low-latency lock, connection mode awareness
- `NetPlayModels.kt` - `ConnectionMode` enum
- `WifiDirectManager.kt` - Wi-Fi Direct peer discovery (new)
- `NetworkHelper.kt` - IP detection with `NetworkInterface` fallback for hotspot mode

**Resources**
- `AndroidManifest.xml` - Added `WAKE_LOCK`, WiFi, and location permissions
- `activity_netplay_setup.xml` - Three-mode toggle UI
- `list_item_netplay_nearby_host.xml` - Layout for discovered local hosts (new)
- `strings.xml` - Connection mode and Wi-Fi Direct strings
- `NSMB Odin Controller.ini` - Bundled Wiimote profile

---

## Building

Standard Dolphin Android build:

```bash
export ANDROID_HOME=/path/to/android-sdk
cd Source/Android
./gradlew assembleDebug
```

APK output: `Source/Android/app/build/outputs/apk/debug/app-debug.apk`

---

## Credits

This project was built entirely through AI-assisted development. All code was generated by **Claude Opus 4.6** (Anthropic) and directed, tested, and validated by the maintainer. The AI wrote the code, the human told it what to build and whether it worked. Turns out that's a pretty effective workflow when your second player's controls don't work and you need to trace a pad mapping bug through three layers of JNI.

## License

Same as upstream Dolphin: [GPLv2+](COPYING).

Based on [Dolphin Emulator](https://github.com/dolphin-emu/dolphin). All original Dolphin contributors retain their copyright.
