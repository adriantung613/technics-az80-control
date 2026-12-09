---
name: android-bt-race-debug
description: >-
  Debug and verify Android Bluetooth RFCOMM RACE commands, AccessibilityService
  foreground tracking, and A2DP mode-switch audio guards in technics-az80-control.
  Use when probing AZ80 RACE commands over ADB, diagnosing missing app-switch
  triggers, or fixing A2DP speaker-mute / battery-status issues.
---

# Android Bluetooth RACE & Accessibility Debug Runbook

## 1. Verify AccessibilityService Binding After `adb install -r` or `pm clear`
On Samsung / Android 14+, `adb install -r` can leave `AppMonitorService` stuck in
`Binding services` with `Bound services: {}`. Always check and re-bind after install:

```powershell
adb shell "dumpsys accessibility | grep -E 'Bound services:|Binding services:'"
adb shell settings put secure enabled_accessibility_services ""
Start-Sleep -Seconds 1
adb shell settings put secure enabled_accessibility_services "com.az80control/com.az80control.monitor.AppMonitorService"
```

## 2. Live RACE Probing Over ADB
Debug builds (`FLAG_DEBUGGABLE`) expose `com.az80control.DEBUG_RACE_PROBE` in `Az80Application`:

```powershell
adb logcat -c
adb shell am broadcast -a com.az80control.DEBUG_RACE_PROBE -p com.az80control --es race_id 0CD4
Start-Sleep -Seconds 2
adb logcat -d -s Az80Probe:I Az80BtController:D
```

- Pass optional `--es payload <HEX>` (little-endian for 16-bit IDs/values, matching `Converter.shortToBytes`).
- Always verify `status == 0x00` (`packet[6]`) on `0x5B`/`0x5D` packets; non-zero status (e.g., `0x06` on `0x0CD6` when Partner is in a closed case) must clear stale state rather than display garbage bytes.

## 3. A2DP Mode-Switch Guard & Loop Prevention
- **Per-device mute**: Android tracks `STREAM_MUSIC` mute per output device. Never call `ADJUST_MUTE` while `isA2dpOutputActive()` is `true` (or Bluetooth stays muted after reconnect). Poll briefly (`50 ms`) and retry after `onAudioDevicesRemoved` until `!isA2dpOutputActive()`.
- **No foreground reset on A2DP reboot**: `0x003B` drops A2DP for ~2s. Never clear `lastForegroundPackage` when `!isEarbudsBluetoothConnected()`, and ignore window events while `isSwitchingMode()` is `true`.

## 4. Reference Docs
- [docs/protocol.md](../../../docs/protocol.md)
- [docs/reverse-engineering-and-debugging.md](../../../docs/reverse-engineering-and-debugging.md)
