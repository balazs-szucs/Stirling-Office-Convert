# Visual lines + hyphen splits (PDF -> TXT)

Open `input.pdf`: one justified paragraph, 14 visual lines. Several words are
split across lines at a hyphen (`extraord-` / `inary`, `environ-` / `mental`,
`manage-` / `ment`); the compound `well-known` is split at its own hyphen
twice and also appears whole on the first line.

Open `output.txt` (= `expected.txt`): 8 lines.

- Every wrapped line stays its own line (no mega-paragraph line).
- Split words are rejoined without the hyphen: `extraordinary`,
  `environmental`, `management`.
- Compounds keep their hyphen: `well-known`.

MuPDF's txt output keeps the fragments (`extraord-` / `inary` on separate
lines), so token-sequence similarity against MuPDF is 0.940 both before and
after the fix (the rejoined words differ from MuPDF's fragments); line
agreement improves because the other lines now match MuPDF's lines exactly.
