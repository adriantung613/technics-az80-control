#!/usr/bin/env python3
"""Parse Android btsnoop_hci.log files to extract BLE GATT (ATT) and Classic RFCOMM traffic."""

from __future__ import annotations

import argparse
import datetime
import struct
import sys
from pathlib import Path
from typing import Iterable

BTSNOOP_MAGIC = b"btsnoop\x00"
BTSNOOP_EPOCH_OFFSET_US = 0x00DCDBB30F2F8000  # 1970-01-01 minus 0000-01-01 in microseconds

ATT_OPCODES = {
    0x01: "ERR_RSP",
    0x02: "MTU_REQ",
    0x03: "MTU_RSP",
    0x08: "READ_BY_TYPE_REQ",
    0x09: "READ_BY_TYPE_RSP",
    0x0A: "READ_REQ",
    0x0B: "READ_RSP",
    0x10: "READ_BY_GROUP_REQ",
    0x11: "READ_BY_GROUP_RSP",
    0x12: "WRITE_REQ",
    0x13: "WRITE_RSP",
    0x1B: "NOTIFY",
    0x1D: "INDICATE",
    0x52: "WRITE_CMD",
}


def format_uuid(raw: bytes) -> str:
    """Format a 2-byte or 16-byte little-endian Bluetooth UUID."""
    if len(raw) == 2:
        val = int.from_bytes(raw, "little")
        return f"0x{val:04X}"
    if len(raw) == 16:
        b = raw[::-1]
        return (
            f"{b[0:4].hex()}-{b[4:6].hex()}-{b[6:8].hex()}-"
            f"{b[8:10].hex()}-{b[10:16].hex()}"
        )
    return raw.hex()


def format_timestamp(ts_us: int) -> str:
    unix_us = ts_us - BTSNOOP_EPOCH_OFFSET_US
    if unix_us < 0:
        return str(ts_us)
    dt = datetime.datetime.fromtimestamp(unix_us / 1_000_000, tz=datetime.timezone.utc)
    return dt.strftime("%H:%M:%S.%f")[:-3]


def iter_btsnoop_records(data: bytes) -> Iterable[tuple[int, int, bytes]]:
    """Yield (flags, timestamp_us, hci_packet) from a btsnoop v1 buffer."""
    if not data.startswith(BTSNOOP_MAGIC):
        raise ValueError("Not a valid btsnoop file (missing btsnoop\\0 header)")
    version, datalink = struct.unpack_from(">II", data, 8)
    if version != 1:
        raise ValueError(f"Unsupported btsnoop version: {version}")

    offset = 16
    while offset + 24 <= len(data):
        orig_len, incl_len, flags, drops, ts_us = struct.unpack_from(">IIIIQ", data, offset)
        offset += 24
        pkt = data[offset : offset + incl_len]
        offset += incl_len
        if datalink == 1002 and pkt:  # HCI UART (H4)
            yield flags, ts_us, pkt
        elif datalink == 1001 and pkt:  # Raw HCI
            yield flags, ts_us, pkt


def parse_att_packet(payload: bytes, handles: dict[int, str]) -> str | None:
    if not payload:
        return None
    opcode = payload[0]
    name = ATT_OPCODES.get(opcode, f"ATT_0x{opcode:02X}")

    if opcode == 0x09 and len(payload) >= 2:  # READ_BY_TYPE_RSP (often char declarations)
        entry_len = payload[1]
        pos = 2
        found = []
        while pos + entry_len <= len(payload):
            entry = payload[pos : pos + entry_len]
            if entry_len >= 7:
                # Characteristic declaration: decl_handle(2), props(1), val_handle(2), uuid(2|16)
                val_handle = int.from_bytes(entry[3:5], "little")
                uuid = format_uuid(entry[5:])
                handles[val_handle] = uuid
                found.append(f"0x{val_handle:04X}={uuid}")
            pos += entry_len
        if found:
            return f"{name} [{', '.join(found)}]"
        return None

    if opcode in (0x12, 0x52, 0x1B, 0x1D) and len(payload) >= 3:
        handle = int.from_bytes(payload[1:3], "little")
        value = payload[3:]
        uuid_str = handles.get(handle, "")
        uuid_label = f" ({uuid_str})" if uuid_str else ""
        return f"{name} handle=0x{handle:04X}{uuid_label} len={len(value)} data={value.hex(' ')}"

    return None


def parse_rfcomm_packet(payload: bytes) -> str | None:
    if len(payload) < 4:
        return None
    addr = payload[0]
    ctrl = payload[1]
    dlci = addr >> 2
    frame_type = ctrl & 0xEF
    if frame_type != 0xEF:  # UIH frame only
        return None
    length_byte = payload[2]
    if length_byte & 0x01:
        info_len = length_byte >> 1
        info_start = 3
    else:
        if len(payload) < 4:
            return None
        info_len = (length_byte >> 1) | (payload[3] << 7)
        info_start = 4
    info = payload[info_start : info_start + info_len]
    if dlci == 0 or not info:
        return None
    ascii_preview = "".join(chr(b) if 32 <= b < 127 else "." for b in info)
    return f"RFCOMM dlci={dlci} len={len(info)} data={info.hex(' ')} | {ascii_preview}"


def analyze_btsnoop(path: Path, show_all_rfcomm: bool = False) -> list[str]:
    raw = path.read_bytes()
    handles: dict[int, str] = {}
    lines: list[str] = []

    for flags, ts_us, pkt in iter_btsnoop_records(raw):
        direction = "RX" if (flags & 0x01) else "TX"
        if pkt[0] != 0x02 or len(pkt) < 9:  # HCI ACL Data
            continue
        acl_handle = int.from_bytes(pkt[1:3], "little") & 0x0FFF
        l2cap_len, l2cap_cid = struct.unpack_from("<HH", pkt, 5)
        l2cap_payload = pkt[9 : 9 + l2cap_len]

        if l2cap_cid == 0x0004:  # ATT
            summary = parse_att_packet(l2cap_payload, handles)
            if summary:
                lines.append(f"{format_timestamp(ts_us)} [{direction}] conn=0x{acl_handle:03X} {summary}")
        elif l2cap_cid >= 0x0040:  # Dynamic L2CAP (e.g. RFCOMM)
            summary = parse_rfcomm_packet(l2cap_payload)
            if summary and (show_all_rfcomm or len(l2cap_payload) <= 256):
                lines.append(f"{format_timestamp(ts_us)} [{direction}] conn=0x{acl_handle:03X} {summary}")

    return lines


def main() -> int:
    parser = argparse.ArgumentParser(description="Extract ATT/RFCOMM control packets from btsnoop_hci.log")
    parser.add_argument("log_file", type=Path, help="Path to btsnoop_hci.log")
    parser.add_argument("--all-rfcomm", action="store_true", help="Include larger RFCOMM frames")
    args = parser.parse_args()

    for line in analyze_btsnoop(args.log_file, show_all_rfcomm=args.all_rfcomm):
        print(line)
    return 0


if __name__ == "__main__":
    sys.exit(main())
