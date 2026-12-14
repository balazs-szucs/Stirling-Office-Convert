# Post-BI text (FD763)

Minimized from the SafeDocs corpus file
`Dialects/Dialect-ContentStreamsWithIndirectRefs.pdf` (in
`~/jpdfium-output/public-corpora/safedocs/`).

The content stream contains an inline image (`BI` ... `ID` ... `EI`) whose
dictionary holds a nested dictionary with an indirect reference
(`/Self 5 0 R`), then marked-content and compatibility (`BX`/`EX`) sections
whose dictionaries also hold indirect references. PDFBox's stream parser
stops at the first such dictionary, so text extraction used to keep only
`Inline Image` (11 of 95 non-whitespace characters).

`input.pdf` is that file reduced to one page and a two-pixel image, keeping
the same operators and the same (inaccurate) inline `/Length` value shape.
`output.txt` is the text to extract: every `Tj` string in the stream,
before and after the inline image. The regression test is
`PostBiTextTest` in the `extract` package.
