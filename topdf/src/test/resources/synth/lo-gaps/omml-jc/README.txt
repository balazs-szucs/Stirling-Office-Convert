LO-gaps OMML paragraph-alignment fixture (DOCX -> PDF)
======================================================

input.docx   python-docx generated; each equation paragraph holds one bare
             m:oMath (no m:oMathPara) with a distinctive token.
README.txt   This file.

  leftEqToken    bare m:oMath alone in a paragraph with <w:jc w:val="left"/>
  midEqToken     bare m:oMath alone, no jc (the converter's display default)
  rightEqToken   bare m:oMath alone in a paragraph with <w:jc w:val="right"/>
  inEqToken      m:oMath inline between "beforeEq" and "afterEq" text runs

Oracle: LibreOffice 26.8 headless (--convert-to pdf) puts leftEqToken at the
left margin (x=90.0pt), rightEqToken at the right margin, and midEqToken at
the left margin too for a bare oMath; this converter intentionally keeps its
pre-existing centred display default for the no-jc case (see DocxMathTest
anEquationAloneInItsParagraphIsCentredLikeADisplayEquation), so the fixture
asserts left < mid, right at the right tab, and inline stays inline, without
asserting midEqToken against LibreOffice.

Gap fixed (FD315): an explicit w:jc was overridden by the centred display
tab; ContentReader now honours jc=left/start (no tab) and jc=right/end
(right margin tab) for a lone equation, keeping centre otherwise.

Tests: topdf DocxLoGapsTest converts this input.docx and asserts the glyph
x positions above and that every token survives as extractable text.
