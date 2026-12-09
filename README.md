# Technics EAH-AZ80 Auto Low-Latency Control

Open-source Android controller for the **Technics EAH-AZ80** that automatically switches between **Normal** mode and **Low Latency** mode based on the active foreground app (similar to how Bluetooth Codec Changer switches codecs per app).

## How It Works

1. **Protocol**: Uses the reverse-engineered Airoha RACE over Classic Bluetooth RFCOMM channel (`00000000-0000-0000-0099-aabbccddeeff`) documented in [docs/protocol.md](docs/protocol.md).
2. **Foreground Detection**: A lightweight `AccessibilityService` (`AppMonitorService`) listens for `TYPE_WINDOW_STATE_CHANGED` events without a persistent notification.
3. **Default Normal Policy**: Keeps the earbuds in **Normal** mode by default, switching to **Low Latency** only when a user-selected app is actively in the foreground (and reverting to **Normal** as soon as it leaves the foreground, after a configurable debounce).

## Project Structure

- `android/` — Kotlin + Jetpack Compose Android app (`AZ80 Auto Latency`)
- `docs/protocol.md` — Technics EAH-AZ80 Airoha RACE protocol specification
- `tools/parse_btsnoop.py` — Helper script for inspecting `btsnoop_hci.log` captures
