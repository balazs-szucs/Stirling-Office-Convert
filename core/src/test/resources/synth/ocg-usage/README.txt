FD453 — OCG usage categories beyond View (Print, Export, Editable, Zoom)

input.pdf is a one-page synthetic document (generated with pikepdf; qpdf --check
clean, and PyMuPDF/pdftotext both read the content stream). Each line is drawn
inside its own optional-content marked-content sequence (/OC /L<n> BDC ... EMC).
All groups are ON in the default configuration (/OCProperties /D /BaseState /ON,
/ON lists every group), and /D /AS carries View, Print, Export and Zoom-as-View
auto-state entries listing every group, as Acrobat-style writers emit.

  L0 ALWAYSMARK   View ON,  Print ON,  Export ON
  L1 PRINTMARK    View ON,  Print OFF, Export ON
  L2 EXPORTMARK   View ON,  Print ON,  Export OFF
  L3 ZOOMMINMARK  View/Print/Export ON, Zoom /min 2
  L4 ZOOMMAXMARK  View/Print/Export ON, Zoom /max 0.5
  L5 VIEWOFFMARK  View OFF (the FD47 case), Print/Export ON
  L6 EDITOFFMARK  View/Print/Export ON, Editable /EditableState false

Expected conversion behaviour (output.txt is the plain-text extraction):

  * PRINTMARK and EXPORTMARK are left out. A conversion is an exported,
    printable artifact, so content its author marked off for print
    (/Usage/Print/PrintState /OFF) or for export (/Usage/Export/ExportState
    /OFF) must not leak into the result. The same rule applies to the SVG
    render and to DOCX text, and it propagates through OCMD visibility
    expressions (/VE), which evaluate the same per-group states.
  * VIEWOFFMARK is left out by the pre-existing FD47 /AS View rule.
  * EDITOFFMARK stays in. /Usage/Editable is an editing hint for design
    tools, not a visibility state; it never hides content.
  * ZOOMMINMARK and ZOOMMAXMARK stay in the text extraction and in vector
    (SVG) output: neither has a magnification. A /Usage/Zoom range only
    decides visibility when a raster is baked at a known scale (the slide
    art renderer), where the render scale is the zoom factor (1.0 = 100%):
    outside [min, max] the content is not drawn. See ArtZoomUsageTest.

Generation: pikepdf script building the OCProperties/Usage dictionaries above
and a plain Type1 Helvetica content stream; verified openable by qpdf,
PyMuPDF (which also honours the View-OFF group) and pdftotext.
