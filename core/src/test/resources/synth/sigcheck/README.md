# sigcheck fixtures

Synthetic signed PDFs for `PdfSignatureCheckTest`. Regenerate with
`python3 generate.py [work-dir]` (needs `openssl`); the build does not run
the generator, and the signing time inside the CMS blobs is the generation
time, so regenerated files differ byte for byte.

| File | What it is |
| --- | --- |
| `detached-valid.pdf` | `/adbe.pkcs7.detached`, SHA-256, signed with openssl CMS over the ByteRange bytes |
| `detached-tampered.pdf` | the valid file with one content-stream byte changed after signing |
| `sha1-valid.pdf` | `/adbe.pkcs7.sha1`: the encapsulated content is the SHA-1 digest of the ByteRange bytes |
| `unsigned.pdf` | the same document with an empty Sig field and no `/V` |

The key and self-signed certificate (`CN=FD487 Test Signer`) are throwaway
test material created in the generator's work directory and never committed.
They support internal-consistency checks only (digest match, signature
verifies with the embedded key); they establish no trust chain.
