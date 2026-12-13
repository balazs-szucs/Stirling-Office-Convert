CJK inter-ideograph justification synth (FD691)

input.docx: 9 paragraphs on a narrow measure (Letter, 2.75in side margins, 216pt text width),
10pt Liberation Sans with SimSun as the East Asian font. output.pdf is the same file through
the fixed converter. Paragraphs, in order:

 1 zh justified, no spaces        expands between Han glyphs
 2 zh left, same text as 1        natural Han advance (the twin control for 1)
 3 zh justified, spaces           expands at Han gaps and space gaps alike, uniformly
 4 hello world + Han, justified   Han gaps and space gaps expand; Latin letters stay natural
 5 Korean spaced, justified       expands at word spaces only; Hangul syllables stay natural
 6 Latin justified                expands at word spaces only (inter-word)
 7 2026 + Han, justified          squeezes Han gaps only to fit; digit gaps stay natural
 8 Japanese justified             expands between kanji and kana alike
 9 zh with fullwidth punctuation  expands uniformly, punctuation gaps included

Oracle: Chrome (headless, text-align:justify), measured per character with Range rects.
Chrome's auto and inter-ideograph results are identical on every case above: the expansion
points are the gaps after an ideograph (Han, kana, fullwidth forms, CJK punctuation) and the
gaps after a space, each absorbing an equal share of the slack. Latin letter gaps, digit gaps
and Hangul syllable gaps are never expansion points (pure Hangul justified text stays ragged);
text-justify:inter-character / distribute instead expands every gap, which the DOCX
distribute alignment already did.

DocxCjkJustifyTest converts input.docx afresh and asserts these pitch relations against
left-aligned twins rendered in the same test (justified-minus-left pitch per adjacent
character kind), so the assertions do not depend on the output.pdf bytes or a specific font.

Regeneration: input.docx was built with the DocxDoc test scaffolding (paragraph texts and
justifications above, narrow section) and output.pdf by OfficeToPdf.convert on it.
