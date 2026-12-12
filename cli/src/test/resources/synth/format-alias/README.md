# format-alias fixture
`input.pdf`: one-page PDF with a short readable line.
`output.markdown`: produced by this branch CLI jar with `--format markdown` and `-o output.markdown`.
Expected: the markdown alias is accepted and agrees with the output extension, no clash refusal.
Covered by `FormatAliasTest` and `OutputFormatTest`.
