# btn-generation — generated button appearances honour /MK, /Opt and /DA

Human-openable before/after pair for generated button appearance drawing
(`ButtonAppearances` generation, test: `Pc25WidgetAppearanceTest`).

## input.pdf

One page (200x200), two button widgets without any `/AP`:

- A checkbox (`/V /Yes`, `/AS /Yes`) with `/MK` border colour red, background
  yellow and caption mark `8` (cross), a bold `/BS` border, and a `/DA` in
  ZapfDingbats blue.
- A push button with an `/MK` caption `(Press me)`, grey background, black
  border, and a `/DA` in Helvetica black.

Both render blank: neither widget carries an appearance stream.

## output.pdf

Produced by `PdfToPdfA.convert(input, output, PdfToPdfA.Options.defaults())`
(PDF/A-2b, veraPDF-clean). The generated appearances draw the checkbox with
its red border, yellow face and blue cross, and the push button with its grey
face, border and caption.
