# combining-marks

Synthetic fixture for FD677 Thai/Tamil combining-mark layout. Input: `input.html`;
expected output after the fix: `fixed-output.pdf` (1 page).

What is shown, against Chrome's rendering of the same page:

- **Attachment.** Every above/below mark sits on its own letter: Thai vowel signs
  and tones stacked over them (`กิ๊ก`, `กู๋`, `ที่`), Tamil spacing and
  non-spacing vowel signs (`கி` … `கௌ`), the pulli (`க்`, `தமிழ்`) and the
  conjunct clusters (`க்ஷீ`, `க்ஷு`). The Arial paragraphs show the same text
  drawn through fallback faces, base and marks together.
- **Line-height growth.** At `line-height: normal` the Thai and Tamil lines take
  their fonts' full ascent/descent, so stacked marks do not crowd the lines
  around them. A line whose marks reach past the metrics its font promises
  grows to the marks' ink (covered directly by `CombiningMarkLineTest`).
- **Specified line-height.** The two `line-height: 1` paragraphs of each script
  sit exactly one em apart, gapless, as specified: growth never overrides a
  specified line height.
- **Clipping (known difference).** Chrome clips glyph ink at the red
  `overflow: hidden` boxes; the Word-based layout this converter uses does not
  clip ink to a box — it drops whole lines that do not fit instead, so marks
  can cross the border. The boxes are here to show that difference.

Behavioural coverage lives in `CombiningMarksTest` (this fixture: text intact,
no line starting with a mark, tight pitch), `ShapingTest` (two-part Tamil sign
grouping, unshaped mark attachment) and `CombiningMarkLineTest` (line growth
to mark ink past the font's ascent).
