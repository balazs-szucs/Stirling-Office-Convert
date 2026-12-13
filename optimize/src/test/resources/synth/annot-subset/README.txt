FD620 synth trio: fonts used only in annotation appearances, through :optimize

input.pdf     PDFBox-built PDF (641,587 bytes), 1 page set in Helvetica
              ("PageText", unembedded standard font). Three annotations carry
              text in fully embedded LiberationSans programs the page content
              never uses:
              - FreeText: appearance stream with its own /Resources,
                /FAnnot = Type0 LiberationSans (full), showing (Zebra).
              - Widget (Tx field, kid listed in the page Annots): appearance
                stream with NO /Resources, /FWidget = simple TrueType
                LiberationSans (full) showing (Zebra); that font exists only
                as the AcroForm DR entry.
              - Widget kid NOT listed in the page Annots (reached only through
                the AcroForm field tree): appearance with its own /Resources,
                /FOrphan = Type0 LiberationSans (full), showing (Javelin).

optimized.pdf input.pdf after PdfOptimizer (alwaysRewrite; 234,431 bytes).
              The FreeText font is subset to {Z,e,b,r,a} and the orphan font
              to {J,a,v,e,l,i,n} ('Q' hollowed in both); the DR font stays
              whole, because a viewer may regenerate the widget appearance
              with arbitrary field text. The widget appearance's resourceless
              stream must not block subsetting of the other fonts.

Before the FD620 fix the resourceless widget appearance aborted font
subsetting for the whole document (its font name resolved to nothing), so
the FreeText and orphan fonts stayed whole too.

Regenerate with FD620_REGEN=1 ./gradlew :optimize:test --tests "*AnnotSubsetTest.regenerateTrio*"
(the builder is AnnotSubsetTest.buildInput; dates/IDs are not pinned, so
byte sizes can differ).

Assertions live in AnnotSubsetTest: per-role glyph checks (outlined vs
hollowed) on a fresh optimization of input.pdf and on this optimized.pdf.
