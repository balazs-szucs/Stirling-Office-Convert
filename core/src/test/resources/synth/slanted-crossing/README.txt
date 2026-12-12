A horizontal line crossed by 45-degree text (baseline 92pt from the top; the slanted
text spans x 89.4..167.3, y 75..153 in MuPDF points). Slanted text cannot be a Word run,
so it is drawn as one picture; the horizontal line must survive whole around it.
Open the PDF: a normal line with diagonal words over it. Open output.json: the body has
the paragraph "Normal line one page rotation zero" as one text run, then the picture
(x 87.24, y 71.34, width 79.55, height 76.88, wrap none) with no description. Before the
fix the words inside the picture box were claimed by the picture: the paragraph held
only "rotation zero" (or "Normal" + tab + "rotation zero") and the picture's
description held the fragment "rmal line one pa".
