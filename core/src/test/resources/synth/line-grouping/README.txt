Dense line grouping synth fixture.

input.pdf: one letter page, Helvetica 9pt. Two columns at x=54 and x=318,
52 lines per column at 13.2pt pitch, each line labelled C0Lnn or C1Lnn with
44 characters of filler words (4308 glyphs in total). A rotated (90 degree)
margin note "ROTATED margin note token" sits at the right edge as a control.
Generated with PyMuPDF insert_text, one call per line.

output.txt: PdfToText output for input.pdf on origin/main. The rotated note
comes first, then the left column lines C0L00 to C0L51 in order, then the
right column C1L00 to C1L51. DenseLineGroupingTest converts input.pdf and
compares the result to this file exactly, so any change to line, word or
paragraph grouping on this page fails the test.
