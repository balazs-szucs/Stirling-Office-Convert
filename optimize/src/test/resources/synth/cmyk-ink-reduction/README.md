# DeviceCMYK GCR / total-ink probe (FD30)

`input.pdf` (regenerate: `python3 gen.py input.pdf`) has 6 pages, 200x200pt:

| Page | Content |
|---|---|
| 1 | vector `k`/`K`: (.8,.6,.4,.2) top half, (1,.9,.8,0) bottom half, (.5,.5,.5,.5) stroke |
| 2 | `/DeviceCMYK cs`+`scn` (1,1,1,1) top; `k` (.9,.8,.7,.6) bottom |
| 3 | spots only: Separation PANTONE 185 C (DeviceCMYK alternate), DeviceN [Cyan Magenta] |
| 4 | DeviceCMYK image XObject, 8bpc, explicit identity Decode, all px (.8,.6,.4,.2) |
| 5 | axial shading, DeviceCMYK, Type2 C0 (1,1,1,1) to C1 (.8,.6,.4,.2), Background (1,1,1,1) |
| 6 | inline image `/CS /CMYK` 8bpc identity Decode, all px (.8,.6,.4,.2) |

Optimise with GCR strength 1 and total ink limit 3 (`--optimize --ink-gcr 1 --ink-limit 3`).
Expected arithmetic: drop = min(grey component of CMY, K headroom) moved into K, then
proportional scaling while C+M+Y+K exceeds the limit. Page 3 must not change at all.

Ghostscript 10.08 measurements (72 dpi). `inkcov` reports the page area where a channel
has any ink; `pamcmyk4` channel means are the ink amounts:

| Page | inkcov in -> out (CMYK) | PAM means total in -> out |
|---|---|---|
| 1 | 1 1 1 .495 -> .898 .898 0 1 | 2.3514 -> 1.1262 |
| 2 | 1 1 1 1 -> 1 1 1 1 | 3.5014 -> 2.6000 |
| 3 | 1 1 .495 .495 -> unchanged | 1.5489 -> 1.5489, tiffsep pixel hashes identical incl. PANTONE 185 C |
| 4 | 1 1 1 1 -> 1 1 0 1 | 2.0000 -> 1.1992 |
| 5 | 1 1 1 1 -> 1 1 .995 1 | 3.0002 -> 2.0971 |
| 6 | 1 1 1 1 -> 1 1 0 1 | 2.0000 -> 1.1992 |

Regression test: `CmykInkTest.synthFixtureKeepsSpotsAndReducesDeviceCmyk` plus the
in-code unit/integration tests in the same class.
