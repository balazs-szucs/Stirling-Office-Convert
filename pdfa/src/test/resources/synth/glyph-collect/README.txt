Glyph collection over per-page font copies (FD148).

input.pdf: 12 pages, each carrying its own deep-equal copy of the same
embedded LiberationSans TrueType font (12 font dictionaries, 12 program
streams) and showing the same five lines. This is the shape merged or
stamped PDFs commonly have: one logical font, heavily reused.

pdfa.pdf: input.pdf converted to PDF/A-2b with the grouping fix. The
identical copies are checked and fixed once with the union of their used
codes, so the output carries one compacted subset program for all twelve
dictionaries (13954 bytes total, against 2535920 bytes of input). Text is
unchanged and no glyph beyond the shown lines is in the subset.

GlyphCollectTest.trioFixtureConvertsToTheSameSubset loads these files and
asserts that converting input.pdf again yields byte-identical subset
program bytes and a veraPDF-clean result.
