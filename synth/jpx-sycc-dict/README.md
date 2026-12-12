# JPXDecode subsampled codestream in a DeviceRGB dictionary (pj22)

`input.pdf` page 1, bottom-left cell ("Sub420"): a bare JPEG 2000 codestream
(no JP2 colour-specification box) with three 8-bit components subsampled
1x1 : 2x2 : 2x2, embedded under `/ColorSpace /DeviceRGB`. Component planes
are R = x gradient, G = y gradient (subsampled), B = 200 constant.
Other cells are controls (lossless/irreversible JPX, JBIG2) and page 2
holds hostile variants (2-bit subsampling mismatch, truncated streams,
component-count lie). Generator: `gen_images.py` (OpenJPEG + jbig2enc;
run from the directory holding the script after fixing its `WORK` path).

## Expected vs actual (72 dpi, sample points in PDF points)

| cell / point | Ghostscript 10.08.0 | MuPDF 1.28.5 | SOC before | SOC after |
|---|---|---|---|---|
| Sub420 (50,100) | 64,120,200 | 62,122,200 | **165,15,50** | 64,120,200 |
| Sub420 (100,100) | 128,120,200 | 126,122,200 | **229,79,114** | 128,120,200 |
| Lossless (100,300) | 128,124,128 | 126,125,128 | 128,126,128 | 128,126,128 |

The "before" values are exactly the sYCC inverse conversion applied to the
RGB samples (e.g. Y=64, Cb=120, Cr=200 -> R=64+1.402*72=165), i.e. the JPX
reader's subsampling heuristic overrode the PDF dictionary. Fix:
`ImageBudget.componentsOverridden` now also wraps JPX images in
`JpxSamplesImage` (raw samples through the dictionary colour space) when
`JpxDecoder.inferredSycc` says the reader would infer sYCC, so the
dictionary governs. Streams carrying their own colour specification
(including enumerated sYCC) are unaffected.

Renders: `ghostscript-p1.png`, `mupdf-p1.png` (oracles),
`soc-before-p1.png`, `soc-after-p1.png` (SOC pdf->svg re-rendered in Chrome).
