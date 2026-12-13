Synthetic trio for the ODT writer letter-kerning flag (FD601).

input.html: one paragraph, "Kerning AV pair. Avenue flowing."

Provenance: HTML input reaches the shared document model through
HtmlDocument, which sets StyleSheet.kerning = true. The DOCX writer
honours that flag (StylesPart writes <w:kern w:val="1"/> in the document
defaults). The ODT writer must likewise write
style:letter-kerning="true" in its default paragraph style, and
style:letter-kerning="false" only when the flag is unset. Before the
fix OdtParts.commonStyles hard-coded "false", so HTML to ODT dropped a
flag that HTML to DOCX kept, and a later ODT to DOCX pass (WordRun maps
letter-kerning=true to <w:kern w:val="2"/>) could not recover it.

output.odt: the ODT package produced from the equivalent model document
(StyleSheet.kerning = true, one paragraph "Kerning AV pair.") by
OdtWriter in non-flat (zip package) mode after the fix, and pinned by
OdtLetterKerningSynthTest. Its styles.xml default style
carries style:letter-kerning="true". Unzip and grep styles.xml to check
by hand. The core module cannot depend on the topdf HTML reader, so the
test builds the same model document directly instead of converting
input.html; input.html is kept as the human-openable provenance.

Discriminating cases in OdtLetterKerningSynthTest:
- kerning = true  -> letter-kerning="true", never "false" (fails before fix)
- kerning = false -> letter-kerning="false", never "true" (control)
- trio output.odt re-read and checked for the same flag.
