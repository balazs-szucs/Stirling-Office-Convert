FD638 oblique synthesis trio.

Scenario: italic text in a family that has only a regular face installed. The
converter runs with a system-font-free FontSet, so Arial falls back to the
bundled Liberation Sans Regular and the italic face is missing.

Oracles (same scenario, renamed regular-only font "Fd638Probe"):
- Chrome (HTML print to PDF): synthetic italic Tm shear c = 0.25 for the
  <em> run and for inline-SVG <text font-style="italic">.
- LibreOffice (DOCX to PDF): synthetic italic Tm shear c = 0.3462535606.
- SOC: PdfCanvas.ITALIC_SKEW = 0.2126 (12 degrees), applied in the Tm of every
  segment drawn from a synthetically-italic face.

input.html  HTML <em> run plus inline-SVG italic and upright <text>.
input.docx  DOCX plain / italic / bold-italic / italic-underlined runs (Arial).
output.txt  Expected result of converting input.html with systemFonts(false):
            extracted text and the Tm shear (third matrix component) of every
            text run, in content order. Exactly the em run and the inline-SVG
            italic label are sheared; the plain runs and upright SVG are not.

Regenerate output.txt from a conversion of input.html: dump the page content
stream text matrices (`a b c d e f Tm`; c is the shear) and PDFTextStripper
text, and record them in content order. SvgItalicObliqueTest
trioInputMatchesRecordedSkewAndText pins the load-bearing counts.
