DOCX ruby alignment refinements (w:ruby distribution, multi-line bases, nested ruby) -> PDF

input.docx  Hand-built DOCX (WordprocessingML body, styles copied from the
            docx-ruby fixture) with seven ruby cells, each showing one
            alignment case at rubyPr size 12 half-points (6 pt) over a
            12 pt base unless noted:
            1. distribute with an annotation wider than its base
               (hanzilongword over one hanzi);
            2. distribute with a single-glyph annotation (x) over a wide
               base (BASEWIDE);
            3. right aligned with an annotation wider than its base;
            4. a base with an explicit line break (lineone/linetwo);
            5. a base of 50 hanzi, longer than the text column;
            6. a nested ruby: Tokyo with its reading inside the outer
               base, which carries its own annotation;
            7. a nested ruby inside the annotation text itself.
output.pdf  The same document converted with :topdf (OfficeToPdf).

Expected: annotations stay smaller and above their base text. A
distributed annotation spreads over a wider base, a single distributed
glyph is centred over its base, and when the annotation is the wider
row the base is set by the same alignment (centred for distribute,
right edges aligned for right) inside the widened cell. A base that
breaks -- at an explicit break or because it is longer than the text
column -- is stacked line by line inside the cell, its annotation
sliced across the lines in proportion to the base, so no glyph runs
past the right margin. A nested ruby keeps both of its texts: its
reading sits above its own base inside the outer cell.

Before this fixture the distributed single glyph stuck to the left
edge, explicit breaks in a base collapsed to a space, a base longer
than the column overflowed the margin as one unbreakable cell, and a
nested ruby's annotation was dropped entirely.
