# Reverse-Engineering & Android Debugging Runbook

Notes from building and debugging `technics-az80-control` on Android + Technics EAH-AZ80 (`AB158x`).

## 1. Finding RACE Commands in the Official APK

1. Dump DEX classes from `com.panasonic.technicsaudioconnect` using `dexdump` into scratch text files (`classes_dump.txt` for Airoha SDK, `classes2_dump.txt` for Panasonic UI/MMI).
2. Search `classes_dump.txt` for:
   - `Lcom/airoha/libbase/RaceCommand/packet/pana/RaceCmd*;` — Panasonic custom RACE IDs (`RacePacket.<init>(type=0x5A, raceId, payload)`).
   - `Stage*.genRacePackets` and `parsePayloadAndCheckCompeted` — exact byte layout and endianness (`Converter.shortToBytes` is little-endian).
3. Search `classes2_dump.txt` for `DeviceMmiAiroha3` (AZ80 = `ModelType.EAH_AZ80`, `UnitVersion.VERSION3`) vs `DeviceMmiAiroha4` (AZ100+ features like Spatial Audio/Dolby/Adaptive ANC).

## 2. Live Probing Over ADB (`DEBUG_RACE_PROBE`)

Debug builds register a `DEBUG_RACE_PROBE` receiver in `Az80Application` (`FLAG_DEBUGGABLE` only) and log TX/RX under `Az80Probe`:

```powershell
adb logcat -c
adb shell am broadcast -a com.az80control.DEBUG_RACE_PROBE -p com.az80control --es race_id 0CD4
Start-Sleep -Seconds 2
adb logcat -d -s Az80Probe:I Az80BtController:D
```

With payload:

```powershell
adb shell am broadcast -a com.az80control.DEBUG_RACE_PROBE -p com.az80control --es race_id 0039 --es payload 2000
```

## 3. Android Pitfalls & Fixes

### AccessibilityService Stuck in `Binding` After `adb install -r`
On Samsung / Android 14+, `adb install -r` can leave `AppMonitorService` in `Binding services` with `Bound services: {}` so foreground events stop arriving.
Verify and re-bind via ADB:

```powershell
adb shell "dumpsys accessibility | grep -E 'Bound services:|Binding services:'"
adb shell settings put secure enabled_accessibility_services ""
Start-Sleep -Seconds 1
adb shell settings put secure enabled_accessibility_services "com.az80control/com.az80control.monitor.AppMonitorService"
```

### Muting Phone Speaker During A2DP Mode-Switch Reboot
- Android tracks `STREAM_MUSIC` mute/volume **per output device** (Phone Speaker vs Bluetooth A2DP).
- **Never** call `ADJUST_MUTE` while `isA2dpOutputActive()` is `true`, or Bluetooth itself stays muted after reconnection.
- `onAudioDevicesRemoved` can race slightly with `getDevices(GET_DEVICES_OUTPUTS)`. Pair `onAudioDevicesRemoved` (+ ~80 ms retry) with a short 50 ms poll in `beginSwitchAudioGuard()` so `muteSpeakerOnly()` runs as soon as `!isA2dpOutputActive()`.

### Preserving Foreground State Across `0x003B` Reboots
`0x003B` drops Bluetooth A2DP for ~2 seconds. Do **not** clear `lastForegroundPackage` when `!isEarbudsBluetoothConnected()` and ignore window events while `isSwitchingMode()` is `true`; otherwise, reconnecting A2DP re-triggers `force=true` on the same foreground app in a loop.
