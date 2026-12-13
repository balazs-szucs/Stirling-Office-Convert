Tracked and tight-set text in one page: a 24pt heading at 3pt character spacing (Tc 3),
three 12pt body lines at Tc 2, two untracked control lines, and one 12pt line at Tc -1.
Converting kf8-spacing.pdf to EPUB or AZW3 must keep the tracking as CSS letter-spacing
(about 3pt on the heading, about 2pt on the tracked body, about -1pt on the tight line,
and none on the control lines) instead of dropping it or turning it into font scaling.
Kf8SpacingTest converts this file and checks the AZW3/KF8 text carries those values.
