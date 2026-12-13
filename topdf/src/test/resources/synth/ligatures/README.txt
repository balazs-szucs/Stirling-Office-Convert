Latin ligatures from w14:ligatures (Times New Roman, 18pt).

input.docx has four paragraphs saying "office" (and "flavor waffle" where shown):
  standard:              runs carry <w14:ligatures w14:val="standard"/>
  contextual:            runs carry <w14:ligatures w14:val="standardContextual"/>
  none:                  runs carry <w14:ligatures w14:val="none"/>
  unset:                 runs carry no ligature setting at all

output.pdf is input.docx converted by :topdf. In the first two paragraphs the
fi in "office" and the fl in "flavor"/"waffle" are single ligature glyphs; in
the last two paragraphs f and i (and f and l) stay separate glyphs. Text
extraction still reads every word in full either way: a ligature glyph's
ToUnicode text is its component letters.

Regenerate output.pdf by converting input.docx with :topdf, and see
DocxLigaturesTest for the glyph-level assertions behind this sample.
