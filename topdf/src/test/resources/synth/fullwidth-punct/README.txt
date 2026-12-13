fullwidth-punct -- full-width punctuation form, width and line-edge hanging (synth trio for FD664)
====================================================================================================

input.html   Fourteen justified paragraphs at a 110px measure (5.5em at a 20px font) of the
             shape あああああ<P>あ…, for P in 、。！？：；・ー，．｡､･ｰ, then five wide
             single-form paragraphs. In each hang paragraph the chunk carrying P (the fifth
             kana plus P) overflows the measure by half an em, less than P's own width, so a
             punctuation form that may hang stays at the line end past the measure instead of
             wrapping with its kana. The wide paragraphs record the forms that must survive
             conversion unchanged: full-width (、あいうえお、…。…！…？…：…；…・…ー),
             half-width kana with ､｡･ｰ, Latin letters mixed with full-width punctuation,
             the same Latin text with ASCII , . ! ? : ; (which must stay ASCII), and a
             full-width digit/time sentence (１２：３４；…３，４５０円…).

output.pdf   This converter's HTML->PDF output for input.html after the FD664 fix (regenerate
             with the FullwidthPunctLineEdgeTest HTML case via the :cli jar; re-runs may differ
             only in PDF metadata dates/IDs).

Oracle     Word's overflow punctuation (w:overflowPunct, on by default) as modelled by this
positions  converter's LineBreaker.hanging: before the fix only 、。．，｡､ hung and
             ！？：；・ー wrapped with their kana. The extract side already treated
             ！？：； as hanging (ParagraphMeasure.HANGING), which is the inconsistency this
             lane removes. Chrome (line-break:strict) hangs no punctuation at all, and
             LibreOffice Writer likewise wrapped every form in the same probe, so neither is
             the oracle for hanging; both were probed 2026-12-13 and agree with the converter
             that no line starts with these forms (kinsoku itself is FD493's lane). Form
             preservation was probed end-to-end (HTML->PDF and PDF->DOCX): every form above
             already extracted as itself, full-width never becoming ASCII.

Expected   Each hang paragraph's first line is あああああ<P> and, for full-width P, ends past
             the 110px measure; half-width P fits the measure exactly. The wide paragraphs
             extract verbatim, ASCII punctuation included.
