A superscript "2" in 8pt red, raised 8pt over an 11pt line ("Superscript 2 E=mc2 end",
MuPDF bbox for the 2: x 130.7..135.1, y 223.4..234.4 against the line at y 228.2..243.3).
Open output.json: one paragraph with three runs - "Superscript ", "2 " with
"font":"Arial","size":11,"color":"#FF0000","vertAlign":"super", then "E=mc2 end".
Before the fix the raised 2 was its own paragraph before the line, with no vertAlign,
so it read on its own line above "Superscript E=mc2 end".
