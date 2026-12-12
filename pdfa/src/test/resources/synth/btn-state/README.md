# btn-state — checkbox /V vs /AS divergence (PDF/A normalisation)

Human-openable before/after pair for `fix/ghfeat-form-btn-state`
(`ButtonAppearances.alignState`, test: `GhFeatButtonStateTest`).

## input.pdf

One page (100x100), one merged checkbox widget:

- `/FT /Btn`, `/T (agree)`, `/V /Yes`, `/AS /Off` — the stored value says
  *checked*, the appearance state says *unchecked* (the shape pypdf/pdf-lib
  style fillers produce when they write `/V` without `/AS`).
- `/AP /N` dictionary with a drawn `/Yes` check stream and an empty `/Off`
  stream, so the correct picture already exists in the file.

## output.pdf

Produced by `PdfToPdfA.convert(input, output, PdfToPdfA.Options.defaults())`
(PDF/A-2b). The only intended change: `/AS` becomes `/Yes`, so the saved
PDF/A file draws the check that `/V` already claimed. Verify with veraPDF
(the regression test asserts compliance) and by rendering: input renders an
empty box, output renders the tick.
