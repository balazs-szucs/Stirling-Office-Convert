Tibetan stacks and syllable breaks (FD679)
============================================

input.docx is a three-paragraph Word document in Noto Serif Tibetan at 18pt
(one A4 page, 1in margins). output.pdf is input.docx converted by :topdf
after the tsheg/shad break fix; DocxTibetanTest asserts both the golden and
a fresh conversion end their lines the same way.

Paragraph 1 is a tsheg-separated phrase repeated twenty times:
  BA+O+DA tsheg SA+subjoined-KA+DA tsheg ...
It is far wider than the measure, so it wraps several times. Browsers (the
Chrome probe in subagents/fd679-tibetan/work/) wrap it after a tsheg
(U+0F0B) and never inside a syllable: subjoined consonants (U+0F90-0FBC) and
vowel signs (U+0F71-0F81) are combining marks, so a stack is one cluster.

Paragraph 2 is one line of single stacks separated by spaces:
  KA, KA+AA, KA+I, KA+U, KA+subjoined-YA+I, SA+subjoined-KA+DA,
  OM+GA+subjoined-RA+O.
Each stack measures exactly its base letters' advance in Chrome and in the
AWT/HarfBuzz shaping :topdf uses (14.08pt for a KA stack at 20pt in Noto
Serif Tibetan; subjoined and vowel glyphs contribute no advance), and each
extracts back as its full syllable.

Paragraph 3 is BA+O+DA shad repeated twenty-six times; it wraps after a
shad (U+0F0D), again at syllable boundaries only. The repeat counts are
chosen so that, without tsheg/shad breaks, the cluster fallback would cut
lines inside BA+O+DA - the assertions in DocxTibetanTest discriminate.

Before the fix, Clusters.dictionaryBreaks knew only the Thai/Lao/Khmer/
Myanmar dictionary scripts, so paragraph 1 had no break opportunities at
all and the line breaker fell back to cutting between clusters wherever
the measure ran out - mid-syllable. The fix adds a break after a tsheg or
shad that a letter or digit follows (never before closing punctuation or a
space), which is the single break table the DOCX, PPTX and XLSX layout
paths all consult.

Regenerate output.pdf by converting input.docx with :topdf.
