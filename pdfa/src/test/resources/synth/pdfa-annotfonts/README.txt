FD454 synth trio: fonts used only in annotation appearances

input.pdf   Plain PDF (1,723 bytes), 1 page ("PageText", Helvetica). Three annotations
            carry text in fonts the page content never uses, none embedded:
            - FreeText: appearance stream with its own /Resources,
              /FAnnot = Times-Roman, showing (FreeTextOnly).
            - Widget (Tx field, kid listed in the page Annots): appearance
              stream with NO /Resources, /FWidget = Courier-Bold showing
              (WidgetDRText); that font exists only as the AcroForm DR entry.
            - Widget kid NOT listed in the page Annots (reached only through
              the AcroForm field tree): appearance with its own /Resources,
              /FOrphan = Times-Bold, showing (OrphanText).

pdfa.pdf    input.pdf converted to PDF/A-2b by this module (32,951 bytes). All three
            annotation fonts are substituted/subsetted and embedded
            (+Times-Roman, +Courier-Bold, +Times-Bold), the widget appearance
            keeps its text, and veraPDF passes 2b.

Before the FD454 fix the FreeText case already embedded, but the DR-only
widget lost its appearance text ("Removed content operators that use a
resource the content does not define", because the appearance fell back to
page resources only) and the orphan kid kept its unembedded Times-Bold
(veraPDF passes it anyway: it only traverses page annotations, so this is
proved structurally by PdfaAnnotFontsTest).

Regenerate with FD454_REGEN=1 ./gradlew :pdfa:test --tests "*PdfaAnnotFontsTest.regenerateTrio*"
(the builder is PdfaAnnotFontsTest.buildInput; dates are fixed, but PDFBox
object numbering/IDs and subset prefixes may vary, so byte sizes can differ).

Assertions live in PdfaAnnotFontsTest: every font in every appearance stream
(page Annots plus the field tree) is embedded in both a fresh conversion and
the trio pdfa.pdf, all three appearance texts survive, and veraPDF passes 2b.
