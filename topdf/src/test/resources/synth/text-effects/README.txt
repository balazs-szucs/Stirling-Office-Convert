DOCX run text effects in DOCX to PDF: outline, shadow, emboss and imprint

input.docx is a synthetic Word document with one 36 pt run per line:

  OOO1        plain red control
  OOO2        w:outline, red          hollow letters, stroked in the text colour
  SHADOW3     w:shadow                grey copy offset down-right behind the text
  PLAIN4      plain black control
  EMBOSS5     w:emboss                raised type: white copy up-left, black copy down-right
  IMPRINT6    w:imprint (engraved)    pressed-in type: black copy up-left, white copy down-right
  caps7       w:caps                  shown as CAPS7
  smallcaps8  w:smallCaps             shown as SMALLCAPS8 at the smaller size
  COLOR9      w:color                 blue text
  HIGHLIGHT10 w:highlight             yellow highlight behind the text
  GLOW11      a:effectLst/a:glow     DrawingML glow in run properties: not drawn, text stays plain
  BOTH12      w:outline + w:shadow    hollow red letters with the grey shadow copy

Audit of the converter before this change: w:caps, w:smallCaps, w:color, w:highlight and w:shd were
already rendered. w:outline, w:emboss and w:imprint were parsed into run properties but never used, and
w:shadow was not parsed at all, so those four effects rendered as plain text. (RTF and ODF inputs reach
the same code through generated w:outline/w:shadow/w:emboss/w:imprint elements.)

Expected behaviour (this converter): outline text is struck with PDF text rendering mode 1 (stroke only)
in the text colour at about 3% of the font size, so the letter counters stay page-coloured. Shadow,
emboss and imprint are drawn as filled copies of the glyph outlines behind the text - a hard grey copy
offset by about 6% of the font size for shadow, and black/white edge copies offset by about 3.5% for
emboss and imprint, swapped for engraved type. They are outline paths, never a second copy of the text,
so extraction still reads each word once. Effects combine freely. Colour emoji and math runs take no
effects; shaped (complex-script) runs get the shadow and relief copies from their shaped glyphs.
A DrawingML a:effectLst glow (and reflection or outer shadow carried the same way in run properties)
is unsupported and documented here: the text renders plain instead of glowing.

output.pdf is the converter output for input.docx (CLI conversion). DocxTextEffectsTest locks in the
extraction (each word once, caps and small caps upper-cased) and the pixels: a page-white gap in the
middle of the O ring on the outline line where the filled control is solid, grey shadow pixels below
the baseline where plain capitals end, emboss dark ink below the baseline, imprint ink starting above
the plain cap top, and the blue and yellow of COLOR9 and HIGHLIGHT10.
