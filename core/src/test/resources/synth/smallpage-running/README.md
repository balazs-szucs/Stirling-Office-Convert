# Small-page running head (synthetic trio)

Input: 4 pages at 300x400pt. Every page carries the same running head
("Small Page Running Head", Helvetica 8, baselined 62pt from the top edge),
a large heading, six body lines and a lone page number.

Before the fix the running-head zone was 13% of the page height (52pt on this
page), so the head fell outside it and was copied into the EPUB body on all
4 pages. The zone is now at least 1 inch deep (capped at a quarter of the
page height), which leaves Letter/A4 pages unchanged (13% there is already
over an inch) and strips the head here.

Guards: `SmallPageRunningHeadTest` — repeated small-page head stripped,
a top line that changes on every page kept, Letter-page head still stripped.

The fixed output was produced by the SOC CLI (`:cli:jar`) from `input.pdf`.
