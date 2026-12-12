# Caption sits directly under its figure

Synthetic PDF (input.pdf) and the HTML converted from it (output.html) with the
Stirling Office Convert PDF-to-HTML converter. Open either file in a browser or
PDF viewer to compare them; source.png is the MuPDF render of input.pdf and
html.png is a headless-Chrome screenshot of output.html.

Heading, a linked phrase, a 250x150pt image and a one-line caption 4pt under it. Before the fix the caption paragraph repeated spaceBefore measured from the previous text block, so the emitted figure height was counted twice and the caption appeared 168.8pt below the image. After the fix the gap is the source gap (18.8pt including leading). The link and image are unchanged.
