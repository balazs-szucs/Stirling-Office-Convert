Synthetic tagged PDF with a large structure tree, for the single-index tests.

One page (Helvetica, one "x" per element) and a structure tree with a Document
element holding 3000 Para elements. Each Para holds one marked-content item
(MCID 0 to 2999, in order) and the page carries StructParents 0. The root role
map sends the custom type Para to the standard type P, so Tagging exercises
its role-resolution path without remapping the type to NonStruct.

input.pdf  the source PDF (3001 structure elements, catalog language en-GB)
pdfa.pdf   input.pdf converted to PDF/A-2a by PdfToPdfA (veraPDF compliant);
           the same 3001 elements, with Para still resolving to P

The StructWalksTest fixture test converts input.pdf again and requires one
structure index build for the whole conversion, a veraPDF-compliant result,
and the same element count and resolved types as pdfa.pdf.
