# Title is the only h1; section headings nest

Synthetic PDF (input.pdf) and the HTML converted from it (output.html) with the
Stirling Office Convert PDF-to-HTML converter. Open either file in a browser or
PDF viewer to compare them; source.png is the MuPDF render of input.pdf and
html.png is a headless-Chrome screenshot of output.html.

A 24pt title followed by 18pt, 14pt and 12pt bold section headings with body text. Before the fix both the title and the first section heading were emitted as <h1>, flattening the outline. After the fix they nest h1,h2,h3,h4 with unchanged sizes (pixel diff vs the MuPDF render is identical at 4.53%).
