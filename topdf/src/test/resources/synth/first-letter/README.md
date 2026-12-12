# `::first-letter` fixture

`input.html` exercises the three shapes the implementation takes on:

1. a drop-case paragraph (`p.drop::first-letter`, 36pt bold red),
2. leading punctuation joining the styled run (`p.quote::first-letter`,
   blue 36pt over `“H…`), and
3. a descendant selector (`.article p::first-letter`) whose first letter
   sits inside a nested `<b>`.

`fixed-output.pdf` is the same input converted by `:topdf` (branch fix/exp-html-first-letter). At 100 dpi the styled
glyphs measure 37x33px (red `H`), 55x34px (`“H` in blue) and 26x22px
(green `N`), against Chrome headless print's 37x34, 57x33 and 25x22 on the
same file.

Covered: type, class and descendant selectors as parsed by the existing
cascade; `font-size`/`font-family`/`color`/`font-weight`/`font-style` and
other inherited text properties, so the run is measured with its own style;
descent through nested inline elements to the first text node. A first
character that is a digit (or another number or symbol) is the styled unit
alone, as in CSS, with any leading punctuation travelling with it; digits
and letters after it keep the surrounding style.

Not covered (documented simplifications):

- punctuation immediately following the first letter is not folded in;
- punctuation in a separate text node from the letter, and an element whose
  first content is a nested block, a replaced element or `::before`
  generated content;
- `float` on `::first-letter` (true drop-cap wrapping of following lines):
  the letter is enlarged inline instead;
- `::first-line` is not implemented.
