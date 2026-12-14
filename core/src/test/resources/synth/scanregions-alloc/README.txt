Synthetic scanned-image fixture for ScanRegions allocation reuse.

input.pdf: three letter pages built in code (PDFBox, no corpus material).
Each page is a full-page 150-dpi scan image with a rendering-mode-3 hidden
text layer of two lines.

  Page 1: white paper, solid black masthead block, hidden body lines.
  Page 2: white paper, no block (blank scan), hidden body lines.
  Page 3: light gray paper (200,200,200), solid black block, hidden lines.

output.txt: the concatenated w:t text of converting input.pdf to DOCX with
default options. ScanRegionsAllocTest.trioFixtureKeepsItsHiddenText asserts
the converted text equals output.txt exactly. Page 2 exists to prove that
scratch buffers reused across pages do not leak page 1 ink into page 2, and
page 3 proves the grid is rebuilt correctly at the same page size after the
blank page.
