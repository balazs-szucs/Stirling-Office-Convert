Synthetic prune-unused fixture for :optimize.

input.pdf (hand-built, uncompressed streams) holds one page whose inherited
Resources name a used font (FUsed/UsedFontAAAA), a used form (FmUsed with its
own used font FormUsedFontDDDD), and one unused entry per resource category:
font FUnused (UnusedFontBBBB, FontFile stream FONTFILEUNUSED-MARKER), form
FmDead (FORMDEAD-MARKER), image ImDead (IMAGEDEAD-MARKER), pattern PDead
(PATTERNDEAD-MARKER), shading ShDead (SHADINGDEAD-MARKER), colour space
CSDead (CSDEAD-MARKER), ExtGState GSDead, properties PropDead. It also holds
objects nothing references: a stream (ORPHANSTREAM-MARKER) and a font with its
font file (OrphanFontEEEE, ORPHANFONTFILE-MARKER). Controls that must stay:
the used font and form above, a Stamp annotation whose appearance stream
uses AnnotFontFFFF through its own Resources, and an AcroForm widget whose
default font DRFontCCCC lives only in the AcroForm /DR.

output.pdf is input.pdf after the optimizer rewrite. Every marker above is
gone (check by decompressing the streams, for example with
qpdf --qdf --object-streams=disable) and every control is still present.
PruneUnusedTest.synthFixturePrunesLikeStoredOutput optimizes input.pdf again
and asserts the same kept sets on both files.
