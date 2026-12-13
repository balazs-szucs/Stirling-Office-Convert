FD547 synth trio: XMP packet whitespace fidelity in PDF/A output

input.pdf   Plain PDF, 1 page, with deliberately fat XMP whitespace in both
            packets: a 124-character whitespace run between elements and
            around values (pretty-printing), padded typed values
            (xmp:Rating "4", photoshop:Urgency "5", xmpRights:Marked "True",
            xmpMM:DocumentID GUID, stEvt:when Date in the catalog packet;
            xmp:Rating "3" in the page packet), padded Text values
            (dc:title/creator, xmp:Label, photoshop:City, xmpMM:History
            action), and a 2000-space trailing packet padding before each
            <?xpacket end="w"?>. 13,022 bytes.

pdfa.pdf    input.pdf converted to PDF/A-2b by this module. 4,514 bytes.
            Catalog XMP is rebuilt tight (longest whitespace run 1), the
            padded typed values are stripped to their bare values, and the
            page packet keeps its Rating (stripped) with its trailing
            padding compacted to one newline. Checked with veraPDF: PASS 2b
            (the conversion is also asserted veraPDF-clean at 1b, 3b and 4
            in XmpWhitespaceTest).

Before the FD547 change, the same input failed veraPDF at 1b
(6.7.9-3, "XMP property does not correspond to type") and at 2b/3b
(6.6.2.3.1-2) with 4 failures: the catalog path validated typed values
after stripping whitespace (XmpExtensions.scalar) but serialised them
verbatim, padding included. Inter-element whitespace, padded Text
values and the trailing packet padding were veraPDF-safe but kept, the
trailing padding in page metadata at every level. In page metadata at
2b/3b the padded Rating was instead dropped entirely, because the
predefined-property filter judged the raw bytes with veraPDF's parser,
which rejects padded typed values. The optimize pass already compacted
trailing packet padding (Xmp.withoutPadding, FD245); the PDF/A writer
now matches it for object metadata and strips formatting whitespace
from re-serialised packets (catalog at every level, object packets at
2b/3b when they are re-serialised; object packets at 1b/4 that need no
repair still pass through verbatim apart from the packet padding).
A tight-whitespace copy of the same properties passes veraPDF at every
level before and after the change.

Regenerate with FD547_REGEN=1 ./gradlew :pdfa:test --tests "*XmpWhitespaceTest.regenerateTrio*"
(the builder is XmpWhitespaceTest.synthInput; the input is byte-stable,
the PDF/A output carries the conversion date so its bytes may vary).

Assertions live in XmpWhitespaceTest: veraPDF compliance and tight
typed values at 1b/2b/3b/4, page Rating survival, packet-padding
compaction, and this trio.
