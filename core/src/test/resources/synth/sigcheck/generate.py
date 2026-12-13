#!/usr/bin/env python3
"""Regenerate the synth/sigcheck fixtures with a throwaway openssl key.

Not run by the build: the PDFs are committed. Run by hand when they need
refreshing (the CMS signingTime is 'now', so output is not byte-reproducible):

    python3 generate.py [work-dir]

Writes detached-valid.pdf (adbe.pkcs7.detached, SHA-256),
detached-tampered.pdf (one content byte changed after signing),
sha1-valid.pdf (adbe.pkcs7.sha1: eContent is the SHA-1 of the ByteRange
bytes) and unsigned.pdf (an empty Sig field, no /V) next to this script.
The throwaway self-signed certificate/key are created in the work dir and
never committed; they prove internal digest/signature consistency only,
not trust.
"""

import hashlib
import subprocess
import sys
import tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
CONTENTS_HEX = 16384  # capacity for the CMS blob: 8192 bytes, zero padded
CONTENT = b"BT /F0 24 Tf 72 720 Td (Synth sigcheck) Tj ET\n"


def build_pdf(sub_filter: str | None, signed: bool) -> bytes:
    objects = [
        b"<< /Type /Pages /Kids [2 0 R] /Count 1 >>",
        b"<< /Type /Page /Parent 1 0 R /MediaBox [0 0 612 792] /Resources 3 0 R"
        b" /Contents 4 0 R /Annots [5 0 R] >>",
        b"<< /Font << /F0 << /Type /Font /Subtype /Type1 /BaseFont /Helvetica >> >> >>",
        b"<< /Length " + str(len(CONTENT)).encode() + b" >>\nstream\n" + CONTENT + b"endstream",
    ]
    field = b"<< /Type /Annot /Subtype /Widget /FT /Sig /T (Signature1) /Rect [0 0 0 0] /P 2 0 R"
    if signed:
        field += b" /V 6 0 R"
    objects.append(field + b" >>")
    if signed:
        sig = (
            b"<< /Type /Sig /Filter /Adobe.PPKLite /SubFilter /" + sub_filter.encode()
            + b" /ByteRange [0 0000000000 0000000000 0000000000] /Contents<"
            + b"0" * CONTENTS_HEX
            + b"> /Name (FD487 Test Signer) /M (D:20261213000000Z)"
            + b" /Reason (Synth sigcheck) /Location (SOC tests) >>"
        )
        objects.append(sig)
        objects.append(b"<< /Type /Catalog /Pages 1 0 R /AcroForm << /Fields [5 0 R] /SigFlags 3 >> >>")
    else:
        objects.append(b"<< /Type /Catalog /Pages 1 0 R /AcroForm << /Fields [5 0 R] /SigFlags 3 >> >>")
    out = bytearray(b"%PDF-1.4\n%\xe2\xe3\xcf\xd3\n")
    offsets = []
    for number, body in enumerate(objects, start=1):
        offsets.append(len(out))
        out += f"{number} 0 obj\n".encode() + body + b"\nendobj\n"
    xref = len(out)
    size = len(objects) + 1
    out += f"xref\n0 {size}\n0000000000 65535 f\r\n".encode()
    for at in offsets:
        out += f"{at:010d} 00000 n\r\n".encode()
    out += (
        f"trailer\n<< /Size {size} /Root {len(objects)} 0 R >>\nstartxref\n{xref}\n%%EOF\n"
    ).encode()
    return bytes(out)


def byte_range(pdf: bytearray) -> tuple[int, ...]:
    """Fill the 10-digit placeholders in place; return (a, b, c, d)."""
    contents_at = pdf.index(b"/Contents<") + len(b"/Contents")
    gap_end = pdf.index(b">", contents_at) + 1
    values = (0, contents_at, gap_end, len(pdf) - gap_end)
    at = pdf.index(b"/ByteRange [") + len(b"/ByteRange [")
    token = f"0 {values[1]:010d} {values[2]:010d} {values[3]:010d}".encode()
    pdf[at : at + len(token)] = token
    return values


def covered(pdf: bytes, rng: tuple[int, ...]) -> bytes:
    a, b, c, d = rng
    return pdf[a : a + b] + pdf[c : c + d]


def run(*args: str) -> None:
    subprocess.run(args, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


def sign(pdf: bytearray, work: Path, sub_filter: str) -> bytes:
    rng = byte_range(pdf)
    data = covered(bytes(pdf), rng)
    if sub_filter == "adbe.pkcs7.sha1":
        payload = hashlib.sha1(data).digest()
        (work / "payload.bin").write_bytes(payload)
        extra = ["-nodetach", "-md", "sha1"]
    else:
        payload = data
        extra = ["-md", "sha256"]
    (work / "payload.bin").write_bytes(payload)
    run(
        "openssl", "cms", "-sign", "-binary", "-in", str(work / "payload.bin"),
        "-signer", str(work / "cert.pem"), "-inkey", str(work / "key.pem"),
        "-outform", "DER", "-out", str(work / "sig.der"), *extra,
    )
    cms = (work / "sig.der").read_bytes()
    if sub_filter == "adbe.pkcs7.sha1":
        run("openssl", "cms", "-verify", "-binary", "-noverify", "-inform", "DER", "-in", str(work / "sig.der"),
            "-out", str(work / "verified.bin"))
        assert (work / "verified.bin").read_bytes() == payload, "openssl sha1 verify mismatch"
    else:
        (work / "data.bin").write_bytes(data)
        run("openssl", "cms", "-verify", "-binary", "-noverify", "-inform", "DER", "-in", str(work / "sig.der"),
            "-content", str(work / "data.bin"),
            "-out", str(work / "verified.bin"))
    hexed = cms.hex().encode()
    assert len(hexed) <= CONTENTS_HEX, f"CMS blob too large: {len(cms)} bytes"
    at = pdf.index(b"/Contents<") + len(b"/Contents<")
    pdf[at : at + len(hexed)] = hexed
    return bytes(pdf)


def main() -> None:
    work = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(tempfile.mkdtemp(prefix="sigcheck-"))
    work.mkdir(parents=True, exist_ok=True)
    run(
        "openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes",
        "-keyout", str(work / "key.pem"), "-out", str(work / "cert.pem"),
        "-days", "3650", "-subj", "/CN=FD487 Test Signer/O=Stirling Test",
    )
    detached = sign(bytearray(build_pdf("adbe.pkcs7.detached", True)), work, "adbe.pkcs7.detached")
    (HERE / "detached-valid.pdf").write_bytes(detached)
    tampered = detached.replace(b"(Synth sigcheck)", b"(Synxh sigcheck)")
    assert tampered != detached and len(tampered) == len(detached)
    (HERE / "detached-tampered.pdf").write_bytes(tampered)
    sha1 = sign(bytearray(build_pdf("adbe.pkcs7.sha1", True)), work, "adbe.pkcs7.sha1")
    (HERE / "sha1-valid.pdf").write_bytes(sha1)
    (HERE / "unsigned.pdf").write_bytes(build_pdf("", False))
    print(f"fixtures in {HERE}; throwaway key/cert in {work} (not committed)")


if __name__ == "__main__":
    main()
