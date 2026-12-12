# External SVG files referenced by `<img>`

Bug: a chapter naming an SVG file with `<img src="../images/diagram.svg"/>`
lost the drawing entirely in EPUB→PDF. The reader only decoded raster
pictures for `img`, and an SVG file is not one, so the element rendered as
nothing (inline `<svg>` markup and SVG-wrapped raster pictures already
worked).

Fix (`EpubBook.inlineExternalSvg`): after chapter rewriting, replace such
an `img` with the parsed inline SVG from the package, copying the `img`
width/height/style (and alt as `aria-label`), and rebasing `image`/`use`
hrefs inside the SVG onto the SVG file's directory. Missing or unparsable
SVG files keep the previous behaviour (the `img` stays and renders nothing).

`input.epub` is EPUBCheck-clean and draws a red rectangle labelled
`SVGEXTLABEL` from `images/diagram.svg`. `output.pdf` with the fix contains
that label between the before/after lines; pre-fix it is absent. Regression
test: `EpubToPdfTest.externalSvgFilesAreDrawnWhereTheImgPoints`.
