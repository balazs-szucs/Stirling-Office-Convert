FD407 tight-paragraphs synth trio
==================================

input.pdf   Three paragraphs at a uniform 14pt pitch, flush left, no indents and
            no blank lines between them. Each paragraph's only break cue in the
            source is its short last line (TRIkEND ... ends here now.).
output.epub The same book converted PDF -> EPUB with the fixed converter.

Expected in output.epub (OEBPS/text/ch1.xhtml): three <p> paragraphs for
TRI1/TRI2/TRI3. The first has no margin-top; TRI2 and TRI3 carry
margin-top:5.5pt (half the 11pt body size), the blank-line cue EpubWriter adds
when reflow would otherwise erase the short-last-line cue. Paragraphs that
already carry a source gap or a first-line indent are unchanged; see
EpubTightParagraphTest for those controls (gap keeps margin-top:14pt, indented
keeps text-indent:18pt with no added margin).

Regenerate output.epub with the CLI in this repository:
  office-convert input.pdf -o output.epub
