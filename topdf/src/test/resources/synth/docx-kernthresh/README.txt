DOCX auto-kerning threshold (w:kern) -> PDF

input.docx  Hand-built DOCX (WordprocessingML body) in KernSans, the
            renamed Liberation Sans test font used by
            DocxKernThresholdTest. Lines 1-5 hold the plain token AVAVAV;
            lines 6-10 hold the shaped token AVAVe-acute-AVAV (e plus
            combining acute U+0301, so text shaping applies).
            w:kern val is in half-points: kern pairs from the font apply
            only at or above that size. Line order, top to bottom:
            1 plain 12 pt, w:kern 48 (24 pt threshold): unkerned
            2 plain 12 pt, w:kern 24 (12 pt threshold): kerned, at threshold
            3 plain 24 pt, w:kern 24: kerned, twice the width of line 2
            4 plain 24 pt, w:kern 96 (48 pt threshold): unkerned
            5 plain 12 pt, no w:kern element: unkerned, same width as line 1
            6 shaped 12 pt, w:kern 48: shaped, unkerned
            7 shaped 12 pt, w:kern 24: shaped, kerned, narrower than line 6
            8 shaped 12 pt, no w:kern element: shaped, unkerned, same width as line 6
            9 shaped 24 pt, w:kern 24: shaped, kerned
            10 shaped 24 pt, w:kern 96: shaped, unkerned
output.pdf  The same document converted with :topdf (OfficeToPdf) using
            the KernSans test font.

Expected: equal-size kerned lines are narrower than their gated-off
twins, in plain and shaped runs alike, in measurement and in painting.
Lines with no w:kern element never kern. Before the fix, shaped runs
took the shaper's kern behaviour regardless of the threshold.
