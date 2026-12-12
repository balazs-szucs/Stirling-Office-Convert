# Indented lists must stay lists, not become a table

Synthetic PDF (input.pdf) and the HTML converted from it (output.html) with the
Stirling Office Convert PDF-to-HTML converter. Open either file in a browser or
PDF viewer to compare them; source.png is the MuPDF render of input.pdf and
html.png is a headless-Chrome screenshot of output.html.

Four-probe set: bullet list, heading, numbered list with trailing-dot markers appear as real <ul>/<ol> items. Before the fix, this layout (bullet glyph and item text sharing one table cell, empty second column) was emitted as a two-column <table> and the middle heading was swallowed into a cell. After the fix it is emitted as <ul class=list> with <li> items and the heading as its own heading element.
