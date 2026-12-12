# Signed PDF (placeholder signature)

`input.pdf` carries a `/Type/Sig` dictionary with a real `/ByteRange` and a zeroed
256-byte `/Contents` placeholder (no valid cryptographic signature; the shape is what
matters). Rewriting any signed byte range invalidates the signature, so:

- the file-based `PdfOptimizer.optimize(Path, Path)` copies the input unchanged
  (`optimized.pdf` here is byte-identical to `input.pdf`, sha256 prefix `98dcf2babbd7d7a9`);
- the document-based `PdfOptimizer.optimize(PDDocument, OutputStream)` cannot copy the
  original bytes through (its input is an in-memory document), and merely re-saving the
  document would move the signed bytes, so it refuses with an `IOException` before
  writing anything.

| | input.pdf | optimized.pdf (file API) |
|---|---|---|
| bytes | 1415 | 1415 (identical copy) |
| signature | `/Type/Sig`, `/ByteRange`, `/Contents` present | unchanged |
| pages | 1 | 1 |

Regression tests: `StreamApiSafetyTest`, `PdfOptimizerTest#theDocumentApiRefusesSignedDocuments`.
