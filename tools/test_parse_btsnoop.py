import struct
import tempfile
import unittest
from pathlib import Path

from parse_btsnoop import BTSNOOP_EPOCH_OFFSET_US, BTSNOOP_MAGIC, analyze_btsnoop


def make_btsnoop(records: list[tuple[int, int, bytes]]) -> bytes:
    header = BTSNOOP_MAGIC + struct.pack(">II", 1, 1002)
    chunks = [header]
    for flags, ts_us, payload in records:
        rec_hdr = struct.pack(">IIIIQ", len(payload), len(payload), flags, 0, ts_us)
        chunks.append(rec_hdr + payload)
    return b"".join(chunks)


class ParseBtsnoopTests(unittest.TestCase):
    def test_parses_att_write_cmd(self) -> None:
        # HCI ACL (0x02), handle=0x0040, len=8, L2CAP len=4 cid=0x0004 (ATT), WRITE_CMD(0x52) handle=0x0012 val=01 02
        att = bytes([0x52, 0x12, 0x00, 0x01, 0x02])
        l2cap = struct.pack("<HH", len(att), 0x0004) + att
        hci = bytes([0x02]) + struct.pack("<HH", 0x0040, len(l2cap)) + l2cap
        blob = make_btsnoop([(0, BTSNOOP_EPOCH_OFFSET_US + 1_000_000, hci)])

        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp) / "test.log"
            p.write_bytes(blob)
            lines = analyze_btsnoop(p)

        self.assertEqual(len(lines), 1)
        self.assertIn("WRITE_CMD", lines[0])
        self.assertIn("handle=0x0012", lines[0])
        self.assertIn("01 02", lines[0])


if __name__ == "__main__":
    unittest.main()
