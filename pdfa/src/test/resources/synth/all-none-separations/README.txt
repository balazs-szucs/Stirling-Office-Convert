All/None registration separations with divergent definitions.

input.pdf shows four filled rectangles, each in its own Separation colour
space: S1 and S2 are both named colourant /All but pair different alternate
spaces (DeviceGray vs DeviceRGB with a 3-component tint transform); S3 and
S4 are both named /None with DeviceGray vs DeviceCMYK alternates.

veraPDF rule 6.2.4.4-2 (PDF/A-2) requires every Separation array sharing a
colourant name to carry the same alternate space and tint transform, with
no exception for /All or /None. Converting input.pdf to PDF/A-2b with the
pre-fix converter kept both definitions and failed that rule (12 failed
checks); pdfa.pdf is the fixed converter's output, which renames the
divergent copies (e.g. to /All 2) so each name has one definition, and
passes veraPDF 2b with no failed checks.

Open both files side by side: the four rectangles and the caption should
look the same; compare the colour spaces in a content editor (qpdf --qdf)
to see the renamed colourants in pdfa.pdf. The regression test is
SeparationConsistencyTest in the pdfa module tests.
