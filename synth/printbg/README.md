# printbg synth fixture (chr04)

- `soc-before.html`, real `HtmlWriter` output at base `386b68f8` for a shaded
  paragraph + shaded table cell (also obtainable by stripping
  `print-color-adjust:exact;-webkit-print-color-adjust:exact;` from after).
- `soc-after.html`, same output with `fix/chr04-printbg-exact`.

Print both via Chrome DevTools `Page.printToPDF` with `printBackground:false`
(the protocol default): before drops both shadings (0 px at 72 dpi),
after keeps them (cell #fce4d6 3193 px, paragraph #d9e2f3 5582 px).
Via CLI `--print-to-pdf` both print (CLI forces backgrounds on).

Unit coverage: `core/src/test/java/.../html/HtmlPrintBackgroundTest.java`
(model-built synth cases for paragraph shading, run highlight, cell shading,
text-box fill). Fail-on-base verified, suite green on branch.
