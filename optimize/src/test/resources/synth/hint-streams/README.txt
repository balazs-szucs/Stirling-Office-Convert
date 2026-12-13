FD261 hint-stream / cross-reference table overhead (synth/hint-streams)
========================================================================

Fixture
-------
input.pdf   60-page synthetic PDF (PyMuPDF, one content stream + rectangles per
            page, shared Helvetica), linearized with qpdf 12.4.2:
                qpdf --linearize plain.pdf input.pdf
            139450 bytes. qpdf --check: "File is linearized".
            Linearization data (qpdf --show-linearization):
              /L 139450  /N 60  /H [871 186]  /T 121570
            i.e. the hint stream itself is only 186 bytes. The rest of the
            +3404 bytes over the unlinearized twin (136046) is the duplicated
            first-page xref section (19 rows at offset 215, plus its trailer),
            the linearization dictionary object and its padding.
output.pdf  PdfOptimizer (alwaysRewrite) applied to input.pdf. Not linearized:
            no /Linearized dictionary, exactly one /Type/XRef stream, no
            /XRefStm second table. Optimized size is asserted by
            HintStreamsTest against this file.

Measurements (same synth family, generated with PyMuPDF; linearized with
qpdf --linearize; optimized with PdfOptimizer defaults + alwaysRewrite)
------------------------------------------------------------------------
pages   input   linearized   optimizer   optimizer+linearize   hint bytes
  1     1392    1933         1068        2000                  117
  3     8428    9082         5720        7700                  141
 20     236804  240284       106970      135161                341
120     1279724 1296416      525723      673283                503

Optimizer output rebuilt from a linearized input lands within 6-69 bytes of
the output rebuilt from the plain twin (the linearization dictionary and hint
stream are unreachable after the rewrite, so they are dropped, not copied).

Linearizing an already optimized file is a pure size loss: +932 bytes (+87%)
at 1 page and +147560 (+28%) at 120 pages. The hint stream accounts for only
117-503 of that; the rest is the duplicated xref section and qpdf unpacking
the object streams. There is therefore no benefit to carrying hint tables in
optimized output, and none are emitted.

Fix in this change
------------------
Rewrite.xrefStream always emitted the PNG predictor (DecodeParms dict plus
one tag byte per row) for the single xref stream. On small files that loses:
measured on the synth outputs above, predictor+dict vs raw rows was
81 vs 37 bytes (1 page), 101 vs 49 (3 pages), ~188 vs ~146 (20 pages);
only the 120-page table still benefited. The writer now compresses both
encodings (effort-best, plain quick and level 9) and keeps the smaller total,
dictionary included, so no encoding can regress. Post-fix optimizer sizes:
1 page 1026 (was 1068, predictor dropped), 3 pages 5720, 20 pages 106970,
120 pages 525723; trio input 139450 -> output 21300. Linearizing that trio
output with qpdf costs 21300 -> 36268 (+14968), which is the overhead this
optimizer avoids by not emitting linearized files at all.

Object-stream packing was also measured as a candidate bloat source and
ruled out: for the 1-page synth the packed objects cost 304 bytes in their
object stream vs 330 bytes written plain, so packing already wins there.

Validation
----------
qpdf --check passes on input.pdf ("File is linearized"), output.pdf, and on
qpdf --linearize applied to output.pdf ("File is linearized"), confirming the
optimized file is a well-formed non-linearized PDF whose linearization by
another tool still works. Tests do not depend on qpdf; they assert the
structural properties and sizes above with PDFBox rendering comparison.
