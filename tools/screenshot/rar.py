"""生成测试用的 RAR5（只存储不压缩）：rar.py 输出路径 根目录 文件..."""
import struct
import sys
import zlib
from pathlib import Path


def vint(n):
    out = bytearray()
    while True:
        byte, n = n & 0x7F, n >> 7
        out.append(byte | (0x80 if n else 0))
        if not n:
            return bytes(out)


def block(body, data=b""):
    sized = vint(len(body)) + body
    return struct.pack("<I", zlib.crc32(sized)) + sized + data


out, root, names = sys.argv[1], Path(sys.argv[2]), sys.argv[3:]
archive = b"Rar!\x1a\x07\x01\x00" + block(vint(1) + vint(0) + vint(0))
for name in names:
    data = (root / name).read_bytes()
    raw = name.encode()
    body = (vint(2) + vint(2) + vint(len(data))  # 文件头，带数据区
            + vint(4) + vint(len(data)) + vint(0o644) + struct.pack("<I", zlib.crc32(data))
            + vint(0) + vint(1) + vint(len(raw)) + raw)  # 不压缩、Unix
    archive += block(body, data)
archive += block(vint(5) + vint(0) + vint(0))
Path(out).write_bytes(archive)
