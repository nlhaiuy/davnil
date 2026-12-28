"""生成测试用的多页 PDF：pdf.py 输出路径"""
import sys

PAGES = 8
objects = ["<< /Type /Catalog /Pages 2 0 R >>", "", "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"]
kids = []
for n in range(1, PAGES + 1):
    stream = f"BT /F1 72 Tf 72 700 Td (Page {n}) Tj ET 0.2 0.4 0.8 rg 72 {600 - n * 50} 450 40 re f"
    objects.append(f"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] "
                   f"/Resources << /Font << /F1 3 0 R >> >> /Contents {len(objects) + 2} 0 R >>")
    kids.append(f"{len(objects)} 0 R")
    objects.append(f"<< /Length {len(stream)} >>\nstream\n{stream}\nendstream")
objects[1] = f"<< /Type /Pages /Kids [{' '.join(kids)}] /Count {PAGES} >>"

out = bytearray(b"%PDF-1.4\n")
offsets = []
for i, body in enumerate(objects, 1):
    offsets.append(len(out))
    out += f"{i} 0 obj\n{body}\nendobj\n".encode()
start = len(out)
out += f"xref\n0 {len(objects) + 1}\n0000000000 65535 f \n".encode()
out += "".join(f"{o:010d} 00000 n \n" for o in offsets).encode()
out += f"trailer\n<< /Size {len(objects) + 1} /Root 1 0 R >>\nstartxref\n{start}\n%%EOF\n".encode()
open(sys.argv[1], "wb").write(out)
