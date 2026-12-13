Synthetic multi-script fixture for the script census cache.

input.pdf holds eight lines, two each in Latin, Greek, Japanese/Chinese
(CJK) and Arabic (right to left), generated with the WorldPdfs test helper
so the PDF carries a ToUnicode map for every glyph.

output.epub is the EPUB conversion of input.pdf on the unmodified code,
with stirling.officeconvert.sourceDateEpoch fixed at 1700000000 so the
OPF modification time is reproducible. Converting input.pdf in code must
produce byte-identical EPUB parts; the writers that do call the script
census per run (PPTX, ODT, RTF, ODP) are covered by in-code synth tests.
