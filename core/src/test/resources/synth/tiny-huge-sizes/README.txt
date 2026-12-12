Page 1: "TinyHalfPointText" in 0.5pt. Page 2: "H" in 401pt.
Open output.json: the tiny run has size 1 (the model's 1pt floor; MuPDF reports 0.5pt).
Before the fix it read size 4, scale 50 - laid out 8x too tall and 4x too wide.
The huge run has size 401. Before the fix both scales were rejected as out of range and
the height estimate under-read it as 324.5pt (19% low).
