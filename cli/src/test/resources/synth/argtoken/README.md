# argtoken fixture
`input.pdf`: one-page PDF with a short readable line.
`output.txt`: produced by this branch CLI jar using `--format=txt` and an attached `-o` output path.
Expected: equals and attached option spellings parse, and the text line reaches `output.txt`.
Covered by `ArgSyntaxTest`.
