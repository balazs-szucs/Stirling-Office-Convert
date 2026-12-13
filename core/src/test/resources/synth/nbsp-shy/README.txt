nbsp-shy fixture (FD435, from FD337 C3 evidence)

input.pdf - one page, embedded subset Noto Sans. Body text, verbatim:

    NbspShy fixture
    Alpha<NBSP>beta and gamma delta.
    An exam<SHY>ple with a soft
    hyphen point in the text.

  exactly one U+00A0 NO-BREAK SPACE (between "Alpha" and "beta") and one
  U+00AD SOFT HYPHEN (inside "example", mid-line so it is a source glyph,
  not a line-break hyphen). No other NBSP/SHY anywhere.
  Generated with PyMuPDF inserting the four lines above in an embedded,
  subsetted NotoSans-Regular; `get_text()` on the result returns the
  NBSP and SHY code points above.

output.epub - snapshot of the fixed converter's PDF -> EPUB output for
  input.pdf. (Re-running the conversion differs only in the OPF
  dcterms:modified timestamp; the chapter XHTML is stable.) It must
  contain "Alpha<NBSP>beta" and "exam<SHY>ple".

Expected behaviour asserted by NbspShyTest:

  PDF -> EPUB   U+00A0 kept literal; U+00AD kept literal. Both are valid
                XML 1.0 characters (UTF-8 in XHTML), so a literal soft
                hyphen is safe in EPUB: readers may use it as a
                hyphenation point or ignore it, never a parse error.
  PDF -> TXT    U+00A0 and U+00AD kept literal (UTF-8).
  PDF -> DOCX   U+00A0 kept literal inside <w:t>; U+00AD becomes
                <w:softHyphen/>, the DOCX-native hyphenation point
                (this conversion already existed; FD435 fixes the
                NBSP side and the EPUB/TXT SHY side).

Before the fix: NBSP became a plain space in every lane ("Alpha beta")
and SHY was dropped ("example") in EPUB/TXT. Calibre also drops SHY
in its EPUB/AZW3 lanes (FD337 C3); SOC keeps it per above.
