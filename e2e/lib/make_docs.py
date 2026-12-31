"""Generate synthetic (fictional) resume documents for E2E testing. Stdlib only.

Every person, address and phone number here is invented; nothing is read
from anywhere else. Output is deterministic.
"""
import hashlib
import io
import os
import sys
import zipfile
import zlib

OUT = sys.argv[1]
os.makedirs(OUT, exist_ok=True)


def pdf(lines, pad_bytes=0, with_text=True):
    def esc(s):
        return s.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
    if with_text:
        body = "BT /F1 11 Tf 14 TL 50 760 Td " + " ".join(f"({esc(l)}) Tj T*" for l in lines) + " ET"
    else:
        body = "0.9 g 50 500 200 100 re f"  # a grey rectangle, no text at all
    content = body.encode("latin-1")
    objs = [
        b"<< /Type /Catalog /Pages 2 0 R >>",
        b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
        b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>",
        b"<< /Length %d >>\nstream\n" % len(content) + content + b"\nendstream",
    ]
    if pad_bytes:
        filler = b"0" * pad_bytes
        objs.append(b"<< /Length %d >>\nstream\n" % len(filler) + filler + b"\nendstream")
    out = bytearray(b"%PDF-1.4\n%\xe2\xe3\xcf\xd3\n")
    offsets = []
    for i, o in enumerate(objs, start=1):
        offsets.append(len(out))
        out += b"%d 0 obj\n" % i + o + b"\nendobj\n"
    xref = len(out)
    out += b"xref\n0 %d\n0000000000 65535 f \n" % (len(objs) + 1)
    for off in offsets:
        out += b"%010d 00000 n \n" % off
    out += b"trailer\n<< /Size %d /Root 1 0 R >>\nstartxref\n%d\n%%%%EOF\n" % (len(objs) + 1, xref)
    return bytes(out)


def pdf_objects(objs, trailer_extra=b""):
    """A PDF from numbered object bodies (object i is objs[i-1])."""
    out = bytearray(b"%PDF-1.4\n%\xe2\xe3\xcf\xd3\n")
    offsets = []
    for i, o in enumerate(objs, start=1):
        offsets.append(len(out))
        out += b"%d 0 obj\n" % i + o + b"\nendobj\n"
    xref = len(out)
    out += b"xref\n0 %d\n0000000000 65535 f \n" % (len(objs) + 1)
    for off in offsets:
        out += b"%010d 00000 n \n" % off
    out += b"trailer\n<< /Size %d /Root 1 0 R %s>>\nstartxref\n%d\n%%%%EOF\n" % (len(objs) + 1, trailer_extra, xref)
    return bytes(out)


def pdf_pages(page_count):
    """page_count pages, one short line of text each."""
    font = 3 + 2 * page_count
    objs = [b"<< /Type /Catalog /Pages 2 0 R >>",
            b"<< /Type /Pages /Kids [%s] /Count %d >>" % (b" ".join(b"%d 0 R" % (3 + 2 * i) for i in range(page_count)), page_count)]
    for i in range(page_count):
        content = b"BT /F1 11 Tf 50 760 Td (Synthetic page %d) Tj ET" % (i + 1)
        objs.append(b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 %d 0 R >> >> /Contents %d 0 R >>" % (font, 4 + 2 * i))
        objs.append(b"<< /Length %d >>\nstream\n" % len(content) + content + b"\nendstream")
    objs.append(b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")
    return pdf_objects(objs)


def pdf_with_content(content, filtered=False, trailer_extra=b"", extra_objs=()):
    """One page whose content stream is content (Flate-compressed if filtered)."""
    data = zlib.compress(content, 9) if filtered else content
    flt = b" /Filter /FlateDecode" if filtered else b""
    objs = [b"<< /Type /Catalog /Pages 2 0 R >>",
            b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
            b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>",
            b"<< /Length %d%s >>\nstream\n" % (len(data), flt) + data + b"\nendstream"]
    objs.extend(extra_objs)
    return pdf_objects(objs, trailer_extra)


def docx(lines):
    from xml.sax.saxutils import escape
    paras = "".join(f"<w:p><w:r><w:t xml:space=\"preserve\">{escape(l)}</w:t></w:r></w:p>" for l in lines)
    doc = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
           '<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">'
           f'<w:body>{paras}</w:body></w:document>')
    ct = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
          '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
          '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
          '<Default Extension="xml" ContentType="application/xml"/>'
          '<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>'
          '</Types>')
    rels = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
            '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
            '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>'
            '</Relationships>')
    import io
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("[Content_Types].xml", ct)
        z.writestr("_rels/.rels", rels)
        z.writestr("word/document.xml", doc)
    return buf.getvalue()


# Since Batch 4 (keyword-v2) a skill counts fully only when the experience
# supports it, so the relevant resume's experience evidences its skills.
RELEVANT = [
    "Alex Example",
    "alex.example@example.test | 555-010-0123",
    "Senior Backend Engineer",
    "Skills: Java, Spring Boot, MySQL, Docker, Kubernetes, REST APIs, Git, React, TypeScript, AWS",
    "Experience: built Java microservices with Spring Boot and MySQL; designed REST APIs and SQL schemas.",
    "Shipped the services in Docker on Kubernetes in AWS; Git and CI/CD with GitHub Actions; Agile team.",
]
# The relevant resume as it was before Batch 4: most skills only listed.
LISTED_ONLY = [
    "Sam Listed",
    "sam.listed@example.test | 555-010-0321",
    "Senior Backend Engineer",
    "Skills: Java, Spring Boot, MySQL, Docker, Kubernetes, REST APIs, Git, React, TypeScript, AWS",
    "Experience: built microservices with Spring Boot and MySQL; CI/CD with GitHub Actions; Agile team.",
]
PARTIAL = [
    "Jordan Sample",
    "jordan.sample@example.test | 555-010-0456",
    "Data Engineer",
    "Skills: Python, Django, PostgreSQL, Docker, Git, Pandas",
]
UNRELATED = [
    "Casey Placeholder",
    "casey.placeholder@example.test",
    "Pastry Chef",
    "Experience: laminated doughs, sourdough fermentation, seasonal menu design, food safety.",
]
# Privacy canaries: every value below is synthetic and unique, so the suites can
# prove it never reaches the AI provider or the logs.
CANARY = [
    "Quinn Canaryfield",
    "quinn.canary.7f3a@example.test | +1 415 555 0147 | linkedin.com/in/quinn-canary-7f3a",
    "Date of birth: 04/05/1991",
    "Backend engineer: built Java and Spring Boot services on AWS with Docker.",
]
UNICODE = [
    "Zoë Exämple-Ñúñez 李明 🚀",
    "zoe.example@example.test | +44 555 010 0789",
    "Skills: C++, C#, .NET, Node.js, SQL, GraphQL, HTML5, CSS3",
    "Notes: <script>alert(1)</script> '; DROP TABLE users; -- \"quotes\" & ampersands",
]

files = {
    "resume_relevant.pdf": pdf(RELEVANT),
    "resume_relevant.docx": docx(RELEVANT),
    "resume_partial.docx": docx(PARTIAL),
    "resume_listed_only.pdf": pdf(LISTED_ONLY),
    "resume_unrelated.pdf": pdf(UNRELATED),
    "resume_unicode.docx": docx(UNICODE),
    "resume_canary.pdf": pdf(CANARY),
    "no_text.pdf": pdf([], with_text=False),
    "empty.pdf": b"",
    "corrupted.pdf": b"".join(hashlib.sha256(b"corrupt-%d" % i).digest() for i in range(128)),
    "truncated.pdf": pdf(RELEVANT)[:300],
    "not_really.docx": b"This is plain text pretending to be a DOCX file.\n" * 20,
    "resume.txt": b"Alex Example\nJava Spring Boot\n",
    "image.png": bytes.fromhex("89504e470d0a1a0a0000000d4948445200000001000000010806000000"
                               "1f15c4890000000d49444154789c6300010000050001"
                               "0d0a2db40000000049454e44ae426082"),
    "legacy.doc": b"\xd0\xcf\x11\xe0\xa1\xb1\x1a\xe1" + b"\x00" * 2048,
    "big_1_5mb.pdf": pdf(RELEVANT, pad_bytes=int(1.5 * 1024 * 1024)),
    "big_9_5mb.pdf": pdf(RELEVANT, pad_bytes=int(9.5 * 1024 * 1024)),
    "big_10_5mb.pdf": pdf(RELEVANT, pad_bytes=int(10.5 * 1024 * 1024)),
}
# Documents crafted to cross one upload limit each (Batch 1, P0-4).
_line = "x" * 1000
files["pages_20.pdf"] = pdf_pages(20)
files["pages_21.pdf"] = pdf_pages(21)
files["text_110k.pdf"] = pdf_with_content(
    ("BT /F1 4 Tf 10 780 Td 5 TL " + " ".join(f"({_line}) Tj T*" for _ in range(110)) + " ET").encode("latin-1"))
# An /Encrypt dictionary whose keys match no password: it cannot be opened.
files["encrypted.pdf"] = pdf_with_content(
    b"BT /F1 11 Tf 50 760 Td (Synthetic) Tj ET",
    trailer_extra=b"/Encrypt 6 0 R /ID [<00112233445566778899aabbccddeeff> <00112233445566778899aabbccddeeff>] ",
    extra_objs=[b"<< /Filter /Standard /V 1 /R 2 /Length 40 /P -4 /O <" + b"11" * 32 + b"> /U <" + b"22" * 32 + b"> >>"])
# 64 MiB of content in about 64 KiB.
files["flate_bomb.pdf"] = pdf_with_content(b" " * (64 * 1024 * 1024), filtered=True)


def _rezip(source, replace):
    out = io.BytesIO()
    with zipfile.ZipFile(io.BytesIO(source)) as zin, zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as zout:
        for item in zin.infolist():
            data = zin.read(item.filename)
            zout.writestr(item.filename, replace.get(item.filename, lambda d: d)(data))
    return out.getvalue()


# The main part padded to 4 MiB of whitespace: past the XML limit, from a few KiB.
files["xml_bomb.docx"] = _rezip(docx(RELEVANT), {
    "word/document.xml": lambda d: d.replace(b"<w:body>", b"<w:body>" + b" " * (4 * 1024 * 1024))})
_nw = io.BytesIO()
with zipfile.ZipFile(_nw, "w", zipfile.ZIP_DEFLATED) as _z:
    _z.writestr("notes.txt", "synthetic notes, not a Word document")
files["not_word.docx"] = _nw.getvalue()

for name, data in files.items():
    with open(os.path.join(OUT, name), "wb") as f:
        f.write(data)
    print(f"{name:24} {len(data):>10} bytes")
