Synthetic duplicate embedded font programs (FD295)

input.pdf
  Two A6 pages. Each page embeds the whole LiberationSans-Regular.ttf
  (410,712 decoded bytes) as its own Type0/CIDFontType2 font with
  Identity-H encoding and Identity CIDToGIDMap:
  page 1 shows "Hello", page 2 shows "World".
  Generated with PDFBox by loading the same TTF twice with
  PDType0Font.load(doc, ttf, false), once per page, as if two
  single-page PDFs embedding the same font had been merged.
  The two FontFile2 streams (objects 21 and 22) are byte-identical.

output.pdf
  input.pdf after :optimize with alwaysRewrite(true) and Effort.DEFAULT.
  Before this change each program was subset on its own, giving two
  different hollowed subsets (20,292 and 20,820 decoded bytes) and a
  12,276-byte file. Now the programs are recognised as duplicates and
  both descriptors share one stream subset to the union of the shown
  glyphs (21,196 decoded bytes, object 11), for a 9,295-byte file.
  Extracted text is unchanged: "Hello" then "World".

Merging is deliberately conservative. Programs are pooled only when
their decoded bytes are identical, their FontFile key, subtype and
Length1/2/3 agree, every font using them has exactly the same
BaseFont/FontName (same subset tag and same font after it), the same
descriptor flags, the same Encoding and CIDToGIDMap entries, and no
shown character code maps to a different glyph in any of the fonts.
The shared stream is the subset for the union of all shown codes, so
glyphs used by any page stay outlined and unused glyphs stay hollowed.

FontDedupTest exercises this trio and the programmatic variants:
same setup merges (1 FontFile2 object), different subset tags
(ABCDEF+ / GHIJKL+) stay separate (2 objects), and a stream
CIDToGIDMap in place of Identity stays separate (2 objects).
