#!/usr/bin/env python3
"""Build a deterministic 2-page PDF that BanRead's PdfRenderer and PdfReader can open.

Verification scaffolding, not product code: the file exists so a journey can
push a real PDF into /sdcard/Download and pick it with the system file picker.

    python3 make-fixture-pdf.py /tmp/verify-sample.pdf
"""
import sys


def build_pdf() -> bytes:
    pages_content = [
        b"BT /F1 18 Tf 72 720 Td (BanRead Verify PDF - Page 1) Tj 0 -30 Td /F1 12 Tf (Fixed layout fixture page one.) Tj ET",
        b"BT /F1 18 Tf 72 720 Td (BanRead Verify PDF - Page 2) Tj 0 -30 Td /F1 12 Tf (Fixed layout fixture page two.) Tj ET",
    ]
    objects = []
    # 1: Catalog, 2: Pages, 3: Font, 4..: (Page, Content) pairs
    objects.append(b"1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
    kids = " ".join(f"{4 + 2 * i} 0 R" for i in range(len(pages_content)))
    objects.append(
        f"2 0 obj\n<< /Type /Pages /Kids [{kids}] /Count {len(pages_content)} >>\nendobj\n".encode("ascii")
    )
    objects.append(
        b"3 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n"
    )
    for i, stream in enumerate(pages_content):
        page_id = 4 + 2 * i
        content_id = page_id + 1
        objects.append(
            f"{page_id} 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] "
            f"/Resources << /Font << /F1 3 0 R >> >> /Contents {content_id} 0 R >>\nendobj\n".encode("ascii")
        )
        objects.append(
            f"{content_id} 0 obj\n<< /Length {len(stream)} >>\nstream\n".encode("ascii")
            + stream
            + b"\nendstream\nendobj\n"
        )

    out = bytearray(b"%PDF-1.4\n")
    offsets = [0]
    for obj in objects:
        offsets.append(len(out))
        out.extend(obj)
    xref_pos = len(out)
    out.extend(f"xref\n0 {len(objects) + 1}\n".encode("ascii"))
    out.extend(b"0000000000 65535 f \n")
    for off in offsets[1:]:
        out.extend(f"{off:010d} 00000 n \n".encode("ascii"))
    out.extend(
        f"trailer\n<< /Size {len(objects) + 1} /Root 1 0 R >>\nstartxref\n{xref_pos}\n%%EOF\n".encode("ascii")
    )
    return bytes(out)


def main() -> int:
    out_path = sys.argv[1] if len(sys.argv) > 1 else "/tmp/verify-sample.pdf"
    with open(out_path, "wb") as f:
        f.write(build_pdf())
    print(out_path)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
