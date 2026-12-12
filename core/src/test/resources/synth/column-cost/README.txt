FD102 column-density fixture.

input.pdf: synthetic 6-page PDF, 3 columns (x=50/220/390), 41 lines per
column per page (123 lines/page), Helvetica 11pt on a 16pt pitch. Every
line carries a unique marker token (P<page><column-letter><row>x) and
paint order is reversed rows/columns against logical reading order.
Generated with PyMuPDF (helv) for the FD102 column-cost sweep; generator
script kept with the sweep report (fd102-columncost/synth).

output.docx: produced by origin/main (386b68f8) PdfToDocx with default
options. The FD102 optimisation (memoised ColumnFinder grow phase) leaves
column detection decisions unchanged, so the fixed build produces DOCX
with identical document.xml text and reading order for this input
(verified token-for-token and text-for-text against the base output; the
only byte-level difference in a DOCX package is the core.xml timestamp).
Base quirks visible in input/output (textbox fallback paragraphs, first
and last row of each column carried differently) are pre-existing
origin/main behaviour upstream of this change and are identical pre/post.
