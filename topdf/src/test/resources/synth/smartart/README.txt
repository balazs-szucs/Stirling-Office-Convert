SmartArt diagram in DOCX to PDF: fallback picture, then diagram data text

input.docx is a synthetic Word document holding one SmartArt diagram
(w:drawing whose a:graphicData is a dgm: diagram, 300pt by 100pt) with no
cached drawing shapes (no dsp drawing part). As Word writes it, the diagram
frame is followed inside the same w:drawing by an mc:AlternateContent whose
mc:Fallback holds a second w:drawing framing the fallback picture Word
stored for readers that cannot draw the diagram (a red PNG). The diagram
data part (word/diagrams/data1.xml) has one data node, "NodeAlpha".

Expected behaviour: the cached shapes win when present; otherwise the
fallback picture is rendered at the diagram's saved size (300pt by 100pt at
the left margin), so the paragraph after the diagram ("Below") sits below
the full 100pt height. When there is no fallback picture either, the data
nodes' text is rendered in the diagram's box instead of an empty
placeholder outline. The run-level form (mc:AlternateContent wrapping the
diagram drawing and a w:pict fallback) behaves the same way.

output.pdf is the converter output for input.docx. The same behaviour is
locked in by DocxSmartArtTest, which also covers the text-only and
cached-shapes cases and the run-level fallback form.
