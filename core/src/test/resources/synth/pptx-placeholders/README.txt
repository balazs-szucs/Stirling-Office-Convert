FD249 synth trio: PDF -> PPTX placeholder / master fidelity
=============================================================

input.pdf   5 pages, 960x540pt (16:9), generated with PDFBox
            (Helvetica / Helvetica-Bold, PDPageContentStream):
  slide 1   centred 44pt title "Quarterly Review" + centred 24pt
            "Finance and Operations" below it (title-slide pattern)
  slide 2   left 36pt title "Highlights" + four 24pt bullet items
  slide 3   lone 40pt title "Appendix", no body
  slide 4   no title-size text; a three-line 20pt paragraph block
            plus a small 11pt source line near the bottom
  slide 5   left 36pt title "Findings" + two-line 20pt paragraph,
            plus a small 11pt caption line near the bottom

output.pptx the PPTX produced by PdfToPptx.convert(input.pdf) after
            the FD249 fix. Every part except docProps/core.xml
            (embedded timestamps) must byte-match a fresh conversion
            of input.pdf; PdfToPptxPlaceholdersTest asserts this.

Expected placeholder assignment (asserted in the test):
  slide 1   ctrTitle + sub (idx=1)          -> slideLayout4 (Title Slide)
  slide 2   title + body (idx=1)            -> slideLayout3 (Title and Content)
  slide 3   title only                      -> slideLayout1 (Title Only)
  slide 4   body (idx=1), no title          -> slideLayout3 (Title and Content)
  slide 5   title + body (idx=1), caption   -> slideLayout3; caption stays
            stays a plain text box (txBox), not a placeholder

Placeholder shapes carry <a:noAutofit/> so they keep the frames the
PDF text was drawn in; plain text boxes keep <a:spAutoFit/>.
Layout placeholders have empty <p:spPr/>/lstStyle, so geometry and
text style inherit slide -> layout -> master (txStyles titleStyle /
bodyStyle), while every run still carries its explicit PDF style.
