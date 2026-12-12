Tf-selected-but-unused font fixture (veraPDF 6.2.11.4.1-1)

input.pdf  (779 B, PDF 1.4, hand-built; opens in any reader, shows "Shown")
  Page resources define three unembedded standard Type1 fonts:
    /F1 Helvetica         -- selected with Tf and used to show "Shown"
    /F0 Times-Italic      -- selected with Tf, then a glyph-less show
                             ("BT /F0 36 Tf [] Tj ET"; the empty-array Tj
                             is the kurah2h repro/050 shape - some readers
                             warn "Arg #0 to 'Tj' is wrong type (array)"
                             and skip it, showing no glyph with /F0)
    /F2 Helvetica-Oblique -- selected with Tf, then ET with no show at all
  Content stream:
    BT /F1 12 Tf 50 700 Td (Shown) Tj ET BT /F0 36 Tf [] Tj ET BT /F2 24 Tf ET

output.pdf (PDF/A-2b, generated with this branch's CLI jar:
  ./gradlew :cli:shrunkJar, then
  java -jar cli/build/libs/stirling-office-convert-cli.jar input.pdf \
      --pdfa 2b -o output.pdf --overwrite)
  All three fonts are embedded/substituted, including the two
  Tf-selected-but-unused ones (/F0, /F2). Text layer still reads "Shown".

Why: veraPDF rule 6.2.11.4.1-1 requires every font selected by a Tf
operator to be embedded, whether or not any glyph is shown with it.
On origin/main /F0 and /F2 were left unembedded (silent 6.2.11.4.1-1
failure, same shape as kurah2h repro/050).

Verification:
  /opt/homebrew/bin/verapdf -f 2b output.pdf
  -> compliant; 144 passed rules, 0 failed rules, 0 failed checks
     (6.2.11.4.1-1 passed). The same input converted with an
  origin/main jar fails 6.2.11.4.1-1 (1 failed check) and nothing else.

Regression test: pdfa/src/test/java/.../TfFontEmbedTest.java
(tfSelectedButUnusedFontIsEmbedded builds this same shape in code).
