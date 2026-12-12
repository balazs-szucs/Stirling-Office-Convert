Human-verifiable synth fixture for exp-txt-md-unicode-mono.
input.pdf (PDFBox-built, subset Arial Unicode MS) prints two CJK lines: line 1 then line 2.
Intended reading order: the two lines joined with no space (CJK has no word spaces; line breaking only).
expected.md / output.md: that joined paragraph as plain Markdown.
Before the fix the paragraph was wrapped in backticks as a code span because the Markdown mono-font
regex matched "code" inside "Unicode" in the font name Arial Unicode MS.
