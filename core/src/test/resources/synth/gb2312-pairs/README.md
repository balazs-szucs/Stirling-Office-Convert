# gb2312-pairs fixture
`input.pdf`: copied from the branch test resources; a GB2312-named symbolic font, WinAnsiEncoding, no ToUnicode, GB2312 byte pairs.
`output.txt`: produced by this branch CLI jar converting `input.pdf` to text.
Expected: Han text decoded from the pairs instead of WinAnsi mojibake characters.
Covered by `PairedCjkEncodingTest`.
