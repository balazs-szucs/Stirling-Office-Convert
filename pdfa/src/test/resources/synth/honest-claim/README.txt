Honest-claim (G1) synthetic fixture - Tf-selected font with an unreadable show operand
========================================================================================

input.pdf (782 bytes, hand-written plain PDF 1.4, no embedded fonts)
  Page resources define two standard-14 fonts:
    /F1 Helvetica - shown normally:  BT /F1 24 Tf ... (Shown) Tj ET
    /F2 Courier   - selected with Tf and "shown" with a malformed operand:
                    BT /F2 12 Tf ... [(Selected)] Tj ET
  An array operand to Tj is invalid; lenient readers show the string, strict
  usage scans (SOC FontUsage) cannot read character codes from it. This is
  the kurah2h "050" killer pattern (630-byte veraPDF-corpus file), reduced
  to two fonts on one page. Human-openable: open in any PDF viewer; the
  word "Shown" appears, and "Selected" may or may not render depending on
  the reader's leniency.

origin/main behaviour (silent-invalid, the G1 defect)
  PdfToPdfA.convert(input.pdf -> PDF/A-2b) exits 0 and writes a claiming
  output: /F1 is substituted+embedded, /F2 (Courier) is left unembedded
  because no codes were recorded for it. veraPDF 1.30.3 on that output:
  isCompliant=false, failedRules=1, failedChecks=1, clause 6.2.11.4.1
  test 1 (font program not embedded for a used font). The file still
  declares pdfaid:part=2 conformance=B. Evidence: repository-external
  evidence dir subagents/kurMVP/evidence/origin-fixture-output-2b.pdf.

fix/kurMVP-honest-claim behaviour (refuse the claim)
  The same conversion throws PdfToPdfA.ClaimRefused (code NOT_PDFA) and
  leaves NO output file:
    Refusing to claim PDF/A-2b: the converted file failed its self-audit
    (The font /Courier is not embedded)
  The audit marks a font used when it is current at any show operator
  (Tj/TJ/'/"), regardless of operand shape, then requires its program
  embedded - exactly the veraPDF 6.2.11.4.1 usage rule. A font that is
  only selected (Tf) and never shown with is NOT flagged (veraPDF also
  passes that pattern; verified during development).

Tests
  pdfa HonestClaimRefusalTest.theSynthFixtureRefusesTheClaim loads this
  fixture and asserts refusal + no output file. It compiles against
  origin/main and FAILS there (2 of 3 tests fail; the plain-claim test
  passes), and passes on this branch. HonestClaimApiTest covers the typed
  refusal, stream-overload atomicity, check mode, the G4 recall gate and
  a lying-widths audit unit.

veraPDF oracle (recorded, not gating the build)
  /opt/homebrew/bin/verapdf (1.30.3) -f 2b:
    origin output ......... isCompliant=false (143/144 rules, 6.2.11.4.1-1)
    branch normal output .. isCompliant=true  (144/144 rules, 0 failed checks)
    branch fixture ........ no output file (claim refused before writing)

G4 note: text recall is gated on the same conversion path (input tokens
extracted with SOC's PDFTextStripper must all still extract from the
output). The fixture has no assertable recall behaviour; the gate is
covered by HonestClaimApiTest.recallGateFlagsTokensLostByADestructiveRepair.

Stack note (verification branch stacking the Tf-font embed fix under the honest-claim audit)
========================================================================================
With the font-embedding fix stacked underneath, this fixture's Tf-selected
font is embedded during conversion, the self-audit passes, and the
conversion claims PDF/A-2b (veraPDF-compliant). The honest-claim refusal
tests therefore assert the claimed outcome for this fixture and verify
the refusal path with an incomplete Separation colour space instead,
which conversion does not repair.

output.pdf was made from input.pdf by this branch's CLI in --pdfa 2b mode; conversion claims PDF/A-2b (see above).
