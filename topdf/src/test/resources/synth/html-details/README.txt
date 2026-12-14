HTML fieldset/legend and details/summary fidelity (FD253)

input.html  Synthetic page exercising, in order:
  - a default fieldset (no author border/padding/margin)
  - a fieldset with an author 2px border and 10px padding
  - a fieldset with no legend
  - a fieldset whose legend is not the first child, plus a second legend
  - a closed details, an open details, and open="false" (a boolean
    attribute: its presence alone opens the details, value irrelevant)
  - details with no summary, closed and open (browsers show a default
    summary labelled "Details")
  - a summary that is not the first child, closed (only it shows) and
    open (it is hoisted above the preceding content)
  - a closed details nested inside an open one

output.pdf  This converter's output for input.html (2 pages, A4),
  generated with the packaged CLI from the fix branch.

Expected, per Chrome 158 headless print-to-pdf of the same input
(measured 2026-12-13, letter pages scaled 0.75):
  - Default fieldset: thin gray border, legend text breaks the top
    border (Chrome: DefaultLegend at x=47.25pt, border through the
    lower glyphs; ours: legend in a break in the top border strip).
  - Styled fieldset: legend breaks the 2px top border at its padding
    box; a second legend renders as ordinary content inside, and a
    late first legend is hoisted to the top border.
  - Closed details hide everything except the first summary child;
    open details show all content, with only the first summary
    carrying the disclosure marker (right-pointing ► when closed,
    down-pointing ▼ when open; Chrome draws the same triangles and
    insets the summary text by about one em, ours prints ►/▼ as text
    because the standard fonts here cover U+25BA/U+25BC but not
    U+25B6).
  - The words extracted from ours and from Chrome's print agree
    exactly (apart from Chrome's date/file footer).

Regression tests: HtmlDetailsFieldsetTest (topdf html package) covers
the cases above plus display:none and list-style:none summaries
(no marker), an inline summary (no marker), orphan summaries, and
the default/no-legend fieldset borders.
