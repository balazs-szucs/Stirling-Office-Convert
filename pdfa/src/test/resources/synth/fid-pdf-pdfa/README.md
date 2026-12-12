# Fidelity fixture: 16-bit image and text (PDF/A-1b)

Open `input.pdf` and `pdfa.pdf` side by side. The image is one 16-bit RGB pixel (0xFE01, 0x00FF, 0xFF00) drawn 100x100pt; PDF/A-1 allows only 8 bits per sample, so the converter must scale (253, 1, 254), not truncate the high byte (254, 0, 255). The page text is unchanged.

Measured at generation (fixed code):
- text recall: 1.0 ("Fidelity fixture text" -> "Fidelity fixture text")
- render pixel-diff (share of pixels differing by >24 at 72dpi): 0.0, mean abs diff 0.0
- image samples in pdfa.pdf: [253, 1, 254]
- warnings: [Embedded Helvetica as Helvetica Regular (Helve..., Stored 16-bit images, which PDF/A-1 does not allow, with 8 bits per sample]
- veraPDF PDF/A-1b: pass
