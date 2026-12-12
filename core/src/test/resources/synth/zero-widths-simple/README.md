# Simple font with all-zero /Widths

input.pdf embeds Arial with /Widths entries all zero; the page text is
"Zero Widths". MuPDF extracts it correctly. SOC on main fused the words
("ZeroWidths") because PDFBox advances by the zeroed array.

Expected: extraction is "Zero Widths" (program hmtx advances used only for
codes whose /Widths entry is zero; nonzero widths stand).
