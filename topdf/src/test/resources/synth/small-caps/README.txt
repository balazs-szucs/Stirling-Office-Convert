Small-caps synthesis (FD627)
==============================

input.html : synthetic HTML, 20 pt sans-serif body. No other text, so the
             converted PDF holds exactly these 10 glyphs in reading order:
               1. plain Aa                  chars 0-1   sizes 20, 20 (case kept)
               2. font-variant-caps:small-caps AaBb
                                              chars 2-5   sizes 20, 16, 20, 16
               3. font-variant-caps:all-small-caps AaBb
                                              chars 6-9   sizes 16, 16, 16, 16
             Small capitals are synthesised as capitals at 80% of the run
             size (Word's rule, rounded to the half point in ParaItems);
             all-small-caps also shrinks capitals. There is no smcp/c2sc
             shaping path, so fonts with real small capitals get the same
             synthesised glyphs. Asserted by
             HtmlSmallCapsTest.theSynthFixtureKeepsEveryVariantSize.
             Standalone SVG text (the vector SvgText path) is covered by
             the svg* tests in the same class; inline SVG in HTML takes
             the raster/label path, whose labels are single-size runs.
output.pdf : same input converted by the fixed :topdf converter.
