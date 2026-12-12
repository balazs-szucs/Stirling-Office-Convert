# text-decoration style/colour fixture

`input.html` exercises the decoration styles the HTML painter now carries through
the model and the DOCX intermediate to the PDF painter:

1. dotted red underline (shorthand),
2. wavy blue underline (shorthand),
3. dashed green underline (longhands: `text-decoration-line/style/color`),
4. double purple underline (shorthand, hex colour),
5. plain underline (regression anchor: unchanged solid black).

`output.pdf` is the same input converted by `:topdf`. Before this fix every
coloured/styled line above rendered as a solid black line (probe pixdiff:
SOC saturated-pixel count 0 in all coloured cases vs Chrome's 880–5837 at
150 dpi; see `subagents/chr29-decorations/REPORT.md`).

Covered: `text-decoration` shorthand style + colour tokens (named, hex, and
`rgb()` via the existing colour parser), `text-decoration-style` and
`text-decoration-color` longhands, `currentcolor`/absent colour = text colour.
The shorthand resets style/colour for the element that declares it.

Not covered (still dropped, by design of this fix):

- `text-decoration-thickness` and `text-underline-offset`: the DOCX
  intermediate has no underline thickness/offset a painter can consume, so
  lines keep the font's auto metrics.
- `overline`: the model has no overline field yet.
- `text-decoration-skip-ink`: lines paint continuously through descenders.
- line-through colour: strike still paints in the text colour.
- non-PDF writers (ODT/RTF/HTML/JSON) ignore the new style/colour fields.
- a child element re-declaring `text-decoration: underline` restyles the
  decoration for its own runs instead of painting a second, parent-styled
  line underneath, as CSS propagation requires.
