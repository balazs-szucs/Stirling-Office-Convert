Hostile EPUB chapter entry: OEBPS/c1.xhtml is a few dozen bytes on disk, but its central-directory header declares 600 MB uncompressed.
Attack: zip entry with a lying declared size inflates unbounded into memory (Kf8Writer read every entry with readAllBytes).
Expected: refusal before inflation - 'The book entry OEBPS/c1.xhtml is over 512 MB uncompressed'. An honest small book converts normally.
Honest contrast: `honest.epub` converts normally to `output.pdf`; `lie.epub` is refused before inflation (no output by design).
