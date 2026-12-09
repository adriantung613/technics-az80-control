# Technics EAH-AZ80 Control Protocol (Airoha RACE over RFCOMM)

Reverse-engineered from `com.panasonic.technicsaudioconnect` (`DeviceMmiAiroha3` / Airoha `AB158x` SDK) and live-verified against an EAH-AZ80 over RFCOMM.

## Transport

- **Protocol**: Classic Bluetooth **RFCOMM** (SPP)
- **Service UUID**: `00000000-0000-0000-0099-aabbccddeeff` (Airoha RACE SPP)
- **Framing**: Airoha RACE packet format (little-endian 16-bit length & ID):

| Offset | Field | Size | Description |
| :--- | :--- | :--- | :--- |
| `0` | Header | 1 | `0x05` (channel `0 \| 0x05`) |
| `1` | Type | 1 | `0x5A` (Command), `0x5B` (Response), `0x5D` (Indication) |
| `2..3` | Length | 2 (LE) | `2 + payload.length` |
| `4..5` | Race ID | 2 (LE) | Command identifier |
| `6..` | Payload | `N` | Command-specific bytes (`packet[6]` is status in `0x5B`/`0x5D`: `0x00` = success) |

---

## Verified Working Commands on EAH-AZ80

### 1. Delay Mode (`MusicVideoBuffer`, `0x003A` / `0x003B`)
Backed by `AirohaMmiMgr.setMusicVideoBuffer(byte)` / `getMusicVideoBuffer()`. Changing this reboots/re-negotiates A2DP.
- **Get (`0x003A`)**: `05 5A 02 00 3A 00` → `05 5B 04 00 3A 00 00 <mode>`
- **Set (`0x003B`)**:
  - `0x00` — Automatic (`NORMAL`)
  - `0x01` — Stable Audio / Suppress Interruptions
  - `0x02` — Low Latency (`LOW_LATENCY`, lowest real-world latency on AZ80)

### 2. Codec Priority (`A2DPOption`, `0x0010` / `0x0011`)
- **Get (`0x0010`)**: `05 5A 02 00 10 00` → `05 5B 04 00 10 00 00 <option>`
- **Set (`0x0011`)**:
  - `0x00` — Prioritize Connectivity (SBC)
  - `0x01` — Prioritize Sound Quality (SBC / AAC)
  - `0x11` — Sound Quality + LDAC

### 3. TWS Agent Channel & Role Switch (`0x0CD4` / `0x0CD7`)
- **Check Agent Channel (`0x0CD4`, `MmiStageCheckAgentChannel`)**:
  - TX: `05 5A 02 00 D4 0C`
  - RX: `05 5B 04 00 D4 0C 00 <channel>` (`0x00` = Left is Agent, `0x01` = Right is Agent)
- **Role Switch / Handover (`0x0CD7`, `RaceCmdRoleSwitch`)**:
  - TX: `05 5A 02 00 D7 0C`
  - RX: `05 5B 03 00 D7 0C 00` (ACK), followed ~120 ms later by `05 5D 03 00 D7 0C 00` (completed).
  - Swaps Agent ↔ Partner in runtime RAM without dropping A2DP or RFCOMM; resets on case restart.

### 4. Battery Queries (`0x0CD6` / `0x0040`)
- **TWS Earbud Battery (`0x0CD6`)**:
  - TX: `05 5A 03 00 D6 0C <role>` (`0x00` = Agent, `0x01` = Partner)
  - RX ACK: `05 5B 03 00 D6 0C 00`, followed by Indication `05 5D 05 00 D6 0C <status> <role> <percent>`.
  - **Important**: Always verify `status == 0x00`. When Partner is inside a closed case or still syncing, the earbuds return `status = 0x06` (or `0%` briefly during boot), which should clear Partner to unavailable (`--%`) rather than displaying stale/garbage percentages.
  - Pair with `0x0CD4` (`CheckAgentChannel`) to map Agent/Partner to physical Left/Right.
- **Cradle/Case Battery (`0x0040`)**:
  - TX: `05 5A 02 00 40 00` → `05 5B 04 00 40 00 00 <percent>` (cached by the Agent earbud from the last time a bud was in the open case).

### 5. Status LED (`0x0013` / `0x0014`)
- **Get (`0x0013`)**: `05 5A 02 00 13 00` → `05 5B 04 00 13 00 00 <state>`
- **Set (`0x0014`)**: `05 5A 03 00 14 00 <state>` (`0x00` = Off, `0x01` = On). Controls standby/pairing LED behavior, not continuous flash while worn.

### 6. ANC Strength (`0x0038` / `0x0039`, `NoiseCancelingAdjust`)
- **Get (`0x0038`)**: `05 5A 02 00 38 00` → `05 5B 04 00 38 00 00 <level>`
- **Set (`0x0039`)**: `05 5A 04 00 39 00 <level> <mode>` (`mode`: `0x00` Temporary, `0x01` Execute, `0x02` Save)
- AZ80 range: `-4.0` dB up to `+4.0` dB (`0x20` = `0.0` dB, `0x28` = `+4.0` / 100%).
- Firmware strictly rejects values above `0x28` (`0x29`, `0x2C` return `status = 0x01`).

### 7. Airoha True Game Mode (`0x0901` / `0x1101`)
- **Get (`0x0901`)**: `05 5A 04 00 01 09 06 00`
- **Set (`0x1101`)**: `05 5A 04 00 01 11 <A4|A5> 00` (`0xA4` = On, `0xA5` = Off)
- Firmware ACKs `0x00` without rebooting Bluetooth, but has no noticeable latency effect on AZ80 compared to `0x003B = 0x02`.

---

## Unsupported / Locked on AZ80 Production Firmware

| Feature | RACE ID / NVKey | Live Probe Result |
| :--- | :--- | :--- |
| **LE Audio / LC3** | `0x0059` / `0x005A` | Silently ignored (no response to `0x0059`). |
| **NVKey Read/Write (`A2dpSinkLatency`)** | `0xE440` via `0x0A00` / `0x0A0C` / `0x0A0D` | `0x0A00` returns 0 data bytes; `0x0A0C` returns `status = 0xFC` (locked). |
| **Spatial Audio & Adaptive ANC** | `0x0063` / `0x0064`, `0x0068` | Stubbed out in `DeviceMmiAiroha3` (AZ80); implemented only in `DeviceMmiAiroha4` (AZ100 generation). |
