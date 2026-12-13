RTL logical order + two-column reading order (PDF -> TXT), FD441.

Open input.pdf: three synthesised pages (Helvetica stand-in glyphs with a
ToUnicode map, glyphs placed in visual order as a typesetter would draw them),
one phenomenon per page:
  1. An Arabic RTL paragraph (three lines).
  2. A two-column LTR block, five medium lines per column.
  3. A two-column RTL block, five short lines per column.

Open output.txt: the logical-order text extracted from it — the RTL lines read
in logical (not visual) character order, and each two-column block reads
column-major: every line of the first column, then every line of the second.
Columns are emitted left to right, as bands are throughout the converter;
what changed is that a clear gutter with phrase-length lines now counts as
confident columns instead of being row-interleaved or joined across the gutter.

Regenerate with FD441_REGEN=1 on RtlLogicalOrderTest#regenerateSynthFixture.
