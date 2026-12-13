Line breaking width measurement synth fixture.

input.html holds, top to bottom:
1. a 400 word paragraph in a 110pt column, ragged right (many forced breaks);
2. the same paragraph justified in the same column (same breaks, spread lines);
3. a 150pt column paragraph starting with a 500 character unbroken word and
   ending with a 400 character one (the split path measures prefixes);
4. soft hyphen breaks in a 72pt column: supercalifragilistic with soft
   hyphens between its syllables, repeated.

output.pdf was generated from input.html by the fixed converter
(OfficeToPdf defaults). The per-word positions in it are identical to
those produced from the same input on the unmodified base: the fix answers
every word, trailing space, trimmed line end and long word split width
from per-item prefix sums built in one pass over each item's text, in
exact font units, while shaped and emoji items and items past the prefix
size cap keep their direct measurements. LinebreakMeasureTest covers the
same shapes in code with scanned code point counter assertions (one pass
over the paragraph text, where the base rescanned each word several times
and each long word prefix quadratically).
