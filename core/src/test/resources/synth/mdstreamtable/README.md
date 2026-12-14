# synth/mdstreamtable - stream-mode table → Markdown pipe table fixture

Branch: `fix/ghfeat-txt-mdstreamtable` (GH-FEATURE 3/10, text extraction).

## Input (`input.pdf`, 1 page, hand-generated content stream)
Three text rows at fixed x columns (80/230/380), y=675/620/565, with NO
ruling lines - the "stream" flavour (camelot/tabula terminology) where
columns exist only as alignment/tab stops:
`Name Age City` / `Alice 30 Paris` / `Bob 41 Lyon`.

## Expected (`expected.md`)
A Markdown pipe table (header = first row). Before this branch the
Markdown writer rendered each row as a space-joined paragraph
(`Name Age City`, blank-line separated); the txt writer already emitted
TSV rows via tab stops.

## Output (`output.md`)
`PdfToMarkdown.convert` on `input.pdf` with the patched writer.

## Verify
Unit-level: `MarkdownBlocksTest.tabAlignedParagraphsBecomePipeTable`,
`tabCountChangeStartsNewGroup` (fail on base, pass patched);
`singleTabbedParagraphStaysParagraph` and `twoTabbedParagraphsStayParagraphs` guard the
lone/two-row fallback: only three or more aligned rows become a pipe table.
End-to-end: convert `input.pdf` to Markdown and diff against `expected.md`.
