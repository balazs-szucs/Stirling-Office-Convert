FD389 fixture: collapsible spaces at the start of a line after a forced
break (<br> or a pre-line newline) are dropped, as browsers and ebook
readers render them; white-space:pre keeps its spaces.

input.html    messy HTML: indented source after <br>, after a pre-line
              newline, and inside <pre>.
expected.txt  the lines the PDF must show (Bravo/Delta flush left,
              Foxtrot indented by its three kept spaces).
output.pdf    not committed (PDF bytes are not reproducible); regenerate
              by converting input.html through OfficeToPdf, or run
              HtmlLayoutTest.spacesAfterABreakAreDroppedButPreKeepsThem.
