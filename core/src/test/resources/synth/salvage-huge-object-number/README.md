# Salvage huge object number

`input.pdf` (519 bytes): a one-page document ("Hello PDF-world!") with no
cross-reference table, plus one empty object named `1000000 0 obj`. A corrupt
file can name a very large object number in a few bytes of text; the raw scan
in `Salvage.rebuild` registers it like any other object header.

Before the fix, the rebuilt cross-reference was a single table from 0 to the
largest object number: ~20 MB of free entries for this input (a
`7999999 0 obj` variant rebuilds to 160 MB in ~0.5 s). The rebuilt table now
emits one subsection per run of present objects, so this input rebuilds to
under 1 KB of table and still opens as the same one page.

Covered by `SalvageHugeObjectNumberTest` (in-code via `DamagedPdf`, same shape).
