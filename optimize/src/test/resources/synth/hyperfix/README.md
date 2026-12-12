# Hyperfix synth fixtures (SOC)

`photo-texture-q95.pdf` - human-openable synthetic PDF: one textured
photographic image (1000x750, smooth gradients + seeded noise + ellipses,
JPEG quality 95) placed at exactly 200 dpi (360x270 pt on a 612x792 page).
Generated 2026-12-12 with Pillow (deterministic seed 42) plus a minimal
hand-written PDF wrapper (classic xref, /DCTDecode image XObject).
Valid per `qpdf --check`.

Used by `DownsampleTest.aTexturedJpegPhotoGainsAJpxCandidateAtEquivalentQuality`:
at the low operating point (200 dpi limit, quality 0.8) the relaxed
equivalent-quality JPX trial must beat the Huffman-optimized JPEG candidate
on size at comparable fidelity (PSNR vs source > 26 dB).

`output.pdf` - branch CLI output: `--preset low` on the input above.
