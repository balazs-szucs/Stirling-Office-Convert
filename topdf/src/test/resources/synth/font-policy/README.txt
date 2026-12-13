Missing-font policy synthetic case

input.docx
  Three paragraphs, one run each, in the family ZzMissingProbe4711, which is
  not installed anywhere. One further paragraph in Liberation Sans, which is
  present (it is the font bundled with PDFBox, so it is available even with
  system fonts turned off).

output.pdf
  input.docx converted with a font set that has no system fonts and one empty
  directory, so the only usable family is the bundled Liberation Sans. The
  three missing-font runs are drawn in Liberation Sans and their text still
  extracts.

Expected result of the conversion
  One warning names the missing family, its stand-in and the number of runs
  drawn with the stand-in:

    ZzMissingProbe4711 is not installed; using Liberation Sans; 3 affected runs

  No warning names Liberation Sans, and no run is blank or drawn as a
  missing-glyph box: a family that is missing is substituted, and the
  substitution is reported. Characters that no installed font has are a
  separate case and keep their missing-glyph boxes and script warning.

FontPolicyTest converts input.docx under the same font set, checks the
warning above, and checks that the extracted text matches output.pdf.

Regenerate output.pdf by converting input.docx with system fonts disabled
(an empty font directory and FontSet systemFonts(false)), as the test does.
