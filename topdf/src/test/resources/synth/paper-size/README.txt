Paper-size synth trio (FD436): an HTML page with no @page rule, so its page
geometry comes from the conversion options rather than the document.

input.html   the source page (no size, no margins of its own)
output.pdf   that page converted with --paper-size a5 --margin 36:
             MediaBox 419.53 x 595.28 pt (A5), text inset 36pt from each edge
             (plus the page's own body inset on the sides)

Regenerate output.pdf from this folder with the packaged CLI, e.g.:

    java -jar stirling-office-convert-cli.jar input.html -o output.pdf \
        --paper-size a5 --margin 36

Bytes differ between runs (the PDF carries the conversion time and an ID
derived from it); what must not change is the MediaBox, the text's position
and its words. PaperSizeToPdfTest.theSynthTrioIsWhatPaperSizeAndMarginDraw
converts input.html again with paperSize A5 and margin 36 and checks exactly
those against this file. Without --paper-size/--margin the same input draws
on the usual HTML page instead: A4 (595.3 x 841.9 pt) with 27.75pt margins.
