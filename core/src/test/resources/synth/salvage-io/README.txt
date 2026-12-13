Salvage IO fixture (synthetic, generated in-code shape, no corpus files)

input.pdf (308 bytes, sha256 5d2051d060fc06e52e1b5c3c2751f96f2918f2c008c146d295d6e53db8fc4bf5)
  Plain one-page PDF truncated inside its xref table: objects 1-4 are
  complete, then "xref" and a partial entry, with no trailer/startxref/%%EOF
  recovery data a parser can rely on.

output.pdf (566 bytes, sha256 4f35268023f19cbe878a364f307b49d075fbb18071c446de64e807abc50d5135)
  Byte-exact output of Salvage.rebuild(input.pdf) on the unmodified code and
  on the buffered-copy code alike: the original bytes, a newline, and the
  synthesised xref table/trailer appended by salvage. The buffered inflate
  and output-stream changes must not alter these bytes.

SalvageIoTest.aTruncatedXrefFileIsRecoveredByteForByte rebuilds the input
and compares against output.pdf. The same test class also synthesises, in
code, the larger shapes that cannot be committed as readable fixtures: a
multi-megabyte Flate object stream behind a truncated xref, a Flate stream
cut at 55 percent (no endstream), a Flate stream with one flipped byte, a
missing-catalog file salvaged through PdfFiles, and an encrypted-looking
control that salvage must still refuse.
