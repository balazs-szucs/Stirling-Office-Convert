# fd04-master-next — synth trio

Generated ODF input (`master-next.odt`, by `gen.py` in the FD04 probe set):
master page `First` (portrait letter, header `FIRSTHDR`) declares
`style:next-style-name="Default"`; master `Default` (landscape, header `DEFHDR`).
Body: `PAGE1FIRST` (style `master-page-name="First"`), then `PAGE2NEXT`
(`fo:break-before="page"`, no master name).

LibreOffice 26.8 oracle: page 1 portrait `FIRSTHDR`, page 2 landscape `DEFHDR`.
`fixed-output.pdf` is this converter's output after the fix — same pagination.

Control (`master-nonext`): without `next-style-name`, page 2 stays on `First`
in both LibreOffice and this converter.
