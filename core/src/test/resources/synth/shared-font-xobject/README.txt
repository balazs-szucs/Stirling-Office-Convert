Four pages share one indirect Resources dictionary (one Helvetica font object bound to
/F1../F4, four image XObjects). Each page's only text is its "page N" line at the top,
over a full-page image.

This is the shape of qpdf's shared-font-xobject.pdf test fixture. The text is the page
content, not a running head: because it is the only line on its page, running-head
detection must leave it in the body. Before the fix the lines were accepted as a
numbered running head, held out of the body, and text output came back empty.
Open input.pdf: 'page 1'..'page 4' over grey squares. Convert to .txt: out.txt.
