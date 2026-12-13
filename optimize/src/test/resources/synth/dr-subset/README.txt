FD629 synth trio: AcroForm DR and field widget font subsetting in :optimize

input.pdf   Plain PDF (642,538 bytes), 1 page ("PageText") with three embedded
            LiberationSans Type0 fonts, all whole:
            - /FA on the page, showing (PageText).
            - /FB only in the AcroForm DR (/DR << /FB ... /FC ... >>), used by a
              widget in the page Annots whose appearance stream has NO
              /Resources and shows (WidgetText) through /FB; the field value
              is WidgetText with DA (/FB 12 Tf 0 g).
            - /FC also only in the DR, used by an orphan widget (a field kid
              deliberately not listed in the page Annots) whose appearance
              carries its own /Resources (/FC2 = the same font) and shows
              (GadgetText).

output.pdf  input.pdf optimized by this module (18,799 bytes). Each font is
            subset to exactly the glyphs its content shows: /FA keeps
            PageText, /FB keeps WidgetText and /FC keeps GadgetText; the
            unused sentinel glyphs Z and Q are gone from all three.

Before the FD629 fix all three fonts stayed whole: the DR reference was an
unaccounted extra reference for /FC, and the resource-less /FB appearance
made the whole font-usage scan bail out, which also left the page font /FA
whole whenever such a widget was present.

A DR font that no appearance shows stays whole on purpose (text a user has
yet to enter must still render); that case is locked by
DrFontSubsetTest.aDrFontNoAppearanceShowsStaysWhole and by the existing
FontsTest.aFontTheFormDefaultsAlsoNameIsLeftWhole.

Regenerate with FD629_REGEN=1 ./gradlew :optimize:test --tests "*DrFontSubsetTest.regenerateTrio*"
(the builder is DrFontSubsetTest.buildInput; dates are fixed, but PDFBox
object numbering/IDs and subset bytes may vary, so byte sizes can differ).

Assertions live in DrFontSubsetTest: in both a fresh optimization of
input.pdf and the trio output.pdf, every Type0 program is identified by its
glyph signature (page = P without W/G, widget = W without P/G, gadget = G
without P/W), keeps its shown letters, and drops Z and Q.
