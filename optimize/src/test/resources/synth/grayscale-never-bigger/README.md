# Grayscale must not make the file bigger

`input.pdf` is an already-optimized PDF whose only picture is a 256×256 indexed-colour
image (flate indices compress far better than a gray re-encode). Converting that image
to gray produces a larger stream (8-bit gray samples/JPEG vs. 1-byte palette indices),
so the gray candidate must be rejected and the image kept in colour instead of growing
the file. Gray JPEG candidates are Huffman-optimised before the size comparison so the
comparison is against the exact bytes that would be stored.

| | input.pdf | optimized.pdf (`--optimize --grayscale`) |
|---|---|---|
| bytes | 2388 | 2388 (input copied through) |
| image colour space | /Indexed | /Indexed (kept in colour, with warning) |
| objects | 7 | 7 |

Before the fix this input grew by ~23% under `--grayscale` (2289 → 2825 bytes in the
in-code reproduction). `qpdf --check` passes on both files.
Regression test: `GrayscaleNeverBiggerTest`.
