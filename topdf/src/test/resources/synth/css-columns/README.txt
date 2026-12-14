CSS multi-column layout (HTML -> PDF)

input.html  Synthetic page exercising CSS Multicol in one document, in order:
  1. .balanced   columns: 3 with an 18px column gap and a column rule.
                 The text balances across the three columns and the
                 following paragraph resumes below the tallest column.
  2. .spanned    column-count: 2; the h2 has column-span: all, so it is set
                 across the full width between the balanced text above it
                 and the balanced text that resumes below it.
  3. .bywidth    column-width: 180px alone (the count follows the spec
                 formula floor((width + gap) / (column-width + gap)))
                 with a percentage column-gap (8% of the container width).
  4. .shorthand  columns: 240px 2 (width and count in one shorthand, the
                 used count is the smaller of the two) with the gap
                 shorthand gap: 36px supplying the column gap.
  5. .filled     column-fill: auto at a definite height of 160px: the first
                 column fills to the container height, then the next, and
                 the paragraph after the container sits below 160px.
  6. .sized      a balanced container of definite height 600px: even though
                 its text is short, the container keeps its height and the
                 following paragraph resumes below it.

output.pdf  The PDF this converter produces from input.html. Regenerate it
            from input.html after changing multi-column layout; the
            geometry expectations above are what to check it against.
            Reference geometry was cross-checked against Chrome print
            (headless --print-to-pdf) and the CSS Multicol specification
            formulas for the column count and used column width.
