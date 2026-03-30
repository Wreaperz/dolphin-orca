# Dolphin Orca

A fork of [Dolphin Emulator](https://github.com/dolphin-emu/dolphin) that makes Android NetPlay actually work. Like, *actually* work — not "it connects but nothing happens" work.

Built for the [AYN Thor](https://www.ayn.hk) handheld but should work on any Android device with a gamepad.

---

## Known Issues (aka The Honesty Section)

1. **Disconnecting freezes the other player.** Exiting emulation — whether through the menu or the classic swipe-up-and-pray — leaves the other player(s) staring at a frozen screen until they force-close. Feelsbad. Clean multi-player shutdown is on the list.

2. **Lag varies by mode.** Best performance is Direct IP on the same network (especially hotspot) — the WiFi low-latency lock makes a huge difference here. Set the pad buffer slightly above the highest-ping player and it's genuinely smooth. Traversal server has been tried minimally and resulted in "is this a slideshow?" levels of latency. Needs investigation.

3. **Local discovery doesn't work.** Wi-Fi Direct peer discovery has not once detected another Thor. It *has* detected a Roku TV and a Samsung smart TV, so... that's where we're at. NSD-based discovery is planned to replace this entirely.

---

## What's New (aka What Dolphin Should've Had)

### Real NetPlay on Android

Dolphin's Android app has had netplay UI for a while. What it didn't have was... functioning netplay. Orca fixes the entire boot-to-gameplay pipeline so you can sit next to your friend, both holding Thors, and actually play NSMB Wii together like it's 2009.

**Three connection modes:**

| Mode | How it works | Best for |
|---|---|---|
| **Direct IP** | Enter the host's IP and port. Auto-detects and displays host IP. | Same network, hotspot, or port-forwarded setups |
| **Traversal** | Uses Dolphin's traversal server for NAT hole-punching. Host gets a room code, guest enters it. | Playing over the internet |
| **Local** | mDNS/Wi-Fi Direct discovery of nearby hosts. | Couch co-op without typing IPs (WIP) |

### Auto Controller Mapping

On desktop Dolphin, the host manually assigns players to controller slots through a dialog. On Android, there was no such dialog — so joining players just... had no controllers. Helpful.

Orca auto-assigns every connecting player to the next available GC pad *and* Wii Remote slot. Both maps are handled independently, so your Wii game won't silently ignore player 2 because they were only assigned a GC pad.

### Your Save Data Actually Loads

Vanilla Dolphin Android netplay boots into an empty temporary NAND, cheerfully creating a "new save file" and tossing your 100% completion into the void. Orca fixes this so the host's real save data is loaded into the netplay session. Beat World 8? It'll still be beaten when you start netplay.

### Graceful Disconnect

When one player exits emulation in vanilla Dolphin, the other player's screen freezes permanently. The only fix is force-closing the app — which also means save data cleanup never runs.

Orca detects disconnection (`OnConnectionLost`, `OnMsgStopGame`) and triggers a proper `Core::Stop()` shutdown. This means:
- The remaining player's game exits cleanly instead of freezing
- Wii NAND save data is properly written back
- Swiping up to close the app also triggers a clean shutdown

### WiFi Low-Latency Lock

Android aggressively power-manages the WiFi radio, batching packets every ~100ms to save battery. Great for scrolling Twitter. Terrible for netplay.

Orca acquires a `WIFI_MODE_FULL_LOW_LATENCY` lock when entering the netplay lobby, keeping the radio fully awake. On a local hotspot connection, this can drop ping from 130ms to under 10ms.

### Bundled Controller Profile

Ships with an "NSMB Odin Controller" Wiimote profile pre-configured for New Super Mario Bros. Wii on AYN devices:

| Thor Button | Wii Remote | NSMB Action |
|---|---|---|
| A | 2 | Jump |
| B | 1 | Run / Fireball |
| L1 | A | Bubble |
| R1 | Shake | Spin jump |
| Left Stick | D-Pad | Move |
| Start / Select | + / - | Pause / Menu |

Sideways Wiimote mode enabled by default. Load from Dolphin Settings > Controllers > Wii Remote 1 > Profile.

---

## Modified Files

All changes are in the Android frontend and its JNI bridge. No core emulation logic was modified.

**C++ (JNI)**
- `Source/Android/jni/NetPlay/NetPlayAndroid.cpp` — Auto-assign pad/wiimote mapping, graceful disconnect, save data fix, debug logging
- `Source/Android/jni/NetPlay/NetPlayAndroid.h` — Added `m_current_game_identifier`, `m_current_game_name` fields
- `Source/Android/jni/MainAndroid.cpp` — Added `RunNetPlay` JNI function that passes `BootSessionData` through to the emulation thread

**Kotlin**
- `EmulationFragment.kt` — Routes netplay sessions through `RunNetPlay` instead of `Run`
- `EmulationActivity.kt` — Stops emulation on `onDestroy()` for save persistence
- `NativeLibrary.kt` — Added `RunNetPlay` native declaration
- `NetPlaySetupActivity.kt` — Three-mode connection UI (Direct/Traversal/Local)
- `NetPlayLobbyActivity.kt` — WiFi low-latency lock, connection mode awareness
- `NetPlayModels.kt` — `ConnectionMode` enum
- `WifiDirectManager.kt` — Wi-Fi Direct peer discovery and group management (new file)
- `NetworkHelper.kt` — IP detection with `NetworkInterface` fallback for hotspot mode

**Resources**
- `AndroidManifest.xml` — Added `WAKE_LOCK`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `ACCESS_FINE_LOCATION`, `NEARBY_WIFI_DEVICES` permissions
- `activity_netplay_setup.xml` — Three-mode toggle UI with Direct/Traversal/Local sections
- `list_item_netplay_nearby_host.xml` — Layout for discovered local hosts (new file)
- `strings.xml` — New strings for connection modes and Wi-Fi Direct states
- `NSMB Odin Controller.ini` — Bundled Wiimote profile for AYN devices

---

## Building

Standard Dolphin Android build process:

```bash
export ANDROID_HOME=/path/to/android-sdk
cd Source/Android
./gradlew assembleDebug
```

APK output: `Source/Android/app/build/outputs/apk/debug/app-debug.apk`

---

## License

Same as upstream Dolphin — [GPLv2+](COPYING).

Based on [Dolphin Emulator](https://github.com/dolphin-emu/dolphin). All original Dolphin contributors retain their copyright.
