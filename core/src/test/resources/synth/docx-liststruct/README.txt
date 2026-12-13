input.pdf: one untagged page with a three-level mixed list (decimal /
bullet / lower-letter), a sibling sublist restarting at 5 under the
third parent (labels 5., 6.), the fourth parent (4.), and a bullet
sibling sublist at the same indent. Tokens PAONE..PSBULLETTWO mark the
items in document order.

output.docx: the same document converted PDF -> DOCX with the fix.
The three levels keep ilvl 0/1/2 in numbering instance 1. The sibling
restart at 5 becomes instance 2 at ilvl 1 (parent continuation starts
at 4, sublist starts at 5); the bullet format change becomes instance
3 at ilvl 1 (parent continuation starts at 5). Each level carries an
explicit lvlRestart equal to its parent index (0 at level 0), so Word
restarts a sublevel when its parent is used, matching the inferred
counters.

Before the fix the sublist at 5 flattened to a new top-level list at
ilvl 0 in a new instance, the fourth parent started a third instance
at ilvl 0, and no lvlRestart was emitted.

The regression test DocxListStructTest builds equivalent documents,
asserts numbering.xml and document.xml structure, and reconverts this
input.pdf asserting the same ilvl/numId/start pattern. To reconvert
by hand: OfficeConvert.convert(input.pdf, out.docx).
