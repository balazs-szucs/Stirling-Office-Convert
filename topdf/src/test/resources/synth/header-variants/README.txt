DOCX per-section header/footer variants: titlePg (different first page),
evenAndOddHeaders (odd/even pages), and section-break inheritance of the
header and footer references a section does not define (linked headers).

input.docx - synthetic 11-page document, 4 sections, page breaks inside
sections, continuous page numbering, evenAndOddHeaders on in settings.xml.

  Section 1 (titlePg; default, first and even headers and footers)
    p1 S1FIRSTHDR/S1FIRSTFTR   p2 S1EVENHDR/S1EVENFTR   p3 S1DEFHDR/S1DEFFTR
  Section 2 (titlePg; default and first only, no even)
    p4 S2FIRSTHDR/S2FIRSTFTR (first wins over even on an even page)
    p5 S2 default header: S2DEFHDRTXT, a table cell HDRTABLECELL, a PAGE
       field "S2HPAGE 5" and an inline picture; footer S2DEFFTR
    p6 S1EVENHDR/S1EVENFTR (even header linked from section 1, not the
       section 2 default and not blank)
  Section 3 (no titlePg; default only)
    p7 S3DEFHDR/S3DEFFTR   p8 S1EVENHDR/S1EVENFTR (linked even chain)
  Section 4 (titlePg; defines no header or footer at all)
    p9 S3DEFHDR/S3DEFFTR (its linked first page header is section 3's first
       page header, which is section 3's odd header because section 3 has
       no titlePg; not section 2's first page header)
    p10 S1EVENHDR/S1EVENFTR   p11 S3DEFHDR/S3DEFFTR (linked default)

output.pdf - reference rendering of input.docx by LibreOffice headless
(soffice --headless --convert-to pdf). Its per-page text is the oracle the
test checks this converter against; it is not compared byte for byte.

Generated with raw OOXML (see DocxHeaderVariantsTest for the smaller
in-code cases: a missing first or even header in the first section stays
blank rather than falling back to the default header, and a dormant first
header in a section without titlePg never surfaces in a later section).

Test: DocxHeaderVariantsTest.headerVariantsTrioRendersTheExpectedHeaderOnEveryPage
