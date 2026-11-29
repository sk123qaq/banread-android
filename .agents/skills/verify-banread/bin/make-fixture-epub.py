#!/usr/bin/env python3
"""Build a deterministic 3-chapter EPUB that BanRead can ingest.

Verification scaffolding, not product code: the book exists so a journey can
push a real file into the device's Downloads folder and pick it with the system
file picker, exactly like a user would.

    python3 make-fixture-epub.py /tmp/verify-sample.epub

Keeps the filename ASCII so `adb push` and DocumentsUI stay predictable; the
metadata and chapter text are Chinese so the reader's CJK typesetting is
actually exercised.
"""
import struct
import sys
import zipfile
import zlib

TITLE = "验证之书"
AUTHOR = "BanRead QA"
CHAPTERS = [
    (
        "第一章 春汛",
        "ch1",
        "河面在三月的夜里解冻，冰层沿上游裂开，像有人从峡谷深处撕开一匹白布。\n\n"
        "守闸人听惯了这种声音，仍旧点灯出门，沿着石阶一级一级走到闸口。",
    ),
    (
        "第二章 守闸人",
        "ch2",
        "守闸人姓陆，五十岁上船，五十六岁那年第一次在汛期里睡过整夜。\n\n"
        "他说闸门自己会说话，只是没人肯听。水声一顿，是闸门在换气；水声连着三跳，是要开闸了。",
    ),
    (
        "第三章 灯盏",
        "ch3",
        "灯盏是旧式的，铜座，玻璃罩上有裂纹。\n\n"
        "风过时火苗斜过去，又立起来，像一句被打断又重新开始的话。",
    ),
]


def png(width: int, height: int, rgb: tuple) -> bytes:
    raw = b"".join(b"\x00" + bytes(rgb) * width for _ in range(height))

    def chunk(tag: bytes, data: bytes) -> bytes:
        body = struct.pack(">I", len(data)) + tag + data
        return body + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return (
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", ihdr)
        + chunk(b"IDAT", zlib.compress(raw, 9))
        + chunk(b"IEND", b"")
    )


CONTAINER = """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>"""

NAV = (
    """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" lang="zh-CN">
<head><title>目录</title></head>
<body><nav epub:type="toc" id="toc"><h1>目录</h1><ol>
"""
    + "".join(f'<li><a href="{cid}.xhtml">{title}</a></li>\n' for title, cid, _ in CHAPTERS)
    + """</ol></nav></body></html>"""
)


def opf() -> str:
    manifest = "".join(
        f'    <item id="{cid}" href="{cid}.xhtml" media-type="application/xhtml+xml"/>\n'
        for _, cid, _ in CHAPTERS
    )
    spine = "".join(f'    <itemref idref="{cid}"/>\n' for _, cid, _ in CHAPTERS)
    return f"""<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="uid">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
    <dc:identifier id="uid">urn:uuid:banread-verify-0001</dc:identifier>
    <dc:title>{TITLE}</dc:title>
    <dc:creator>{AUTHOR}</dc:creator>
    <dc:language>zh-CN</dc:language>
    <meta property="dcterms:modified">2026-01-01T00:00:00Z</meta>
  </metadata>
  <manifest>
    <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
    <item id="cover" href="cover.png" media-type="image/png" properties="cover-image"/>
{manifest}  </manifest>
  <spine>
{spine}  </spine>
</package>"""


def chapter_html(title: str, body: str) -> str:
    paragraphs = "".join(f"<p>{p}</p>\n" for p in body.split("\n\n"))
    return f"""<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" lang="zh-CN">
<head><title>{title}</title></head>
<body><section><h2>{title}</h2>
{paragraphs}</section></body></html>"""


def main() -> int:
    out = sys.argv[1] if len(sys.argv) > 1 else "verify-sample.epub"
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        # mimetype must be first and stored, per the EPUB OCF spec.
        z.writestr("mimetype", "application/epub+zip", compress_type=zipfile.ZIP_STORED)
        z.writestr("META-INF/container.xml", CONTAINER)
        z.writestr("OEBPS/content.opf", opf())
        z.writestr("OEBPS/nav.xhtml", NAV)
        z.writestr("OEBPS/cover.png", png(600, 900, (176, 58, 42)))
        for title, cid, body in CHAPTERS:
            z.writestr(f"OEBPS/{cid}.xhtml", chapter_html(title, body))
    print(out)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
