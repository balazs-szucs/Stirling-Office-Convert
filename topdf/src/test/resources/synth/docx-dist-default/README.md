# docx-dist-default: missing distL/distR means the schema default wrap distance

- `input.docx`: a `wp:anchor` picture with `wrapSquare` and no `distL`/`distR`
  attributes (as python-docx and other generators emit), text flowing beside it.
- LibreOffice 26.8 expected behaviour: the schema default distance
  114300 EMU (0.125 in / 9 pt) is kept between the picture and the wrapped text.
- On `origin/main` a missing attribute was read as 0, so the first characters
  of each wrapped line sat flush under the picture's edge.
- `fixed-output.pdf`: after the fix, wrapped lines start 9 pt clear of the
  picture, matching LibreOffice. (The document also carries a footnote,
  an endnote and tracked insertions/deletion; deletion stays hidden here ,
  final view, whereas LibreOffice's import shows it.)
