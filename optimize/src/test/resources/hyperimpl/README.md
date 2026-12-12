# HyperCompress fixtures (SOC)

`input.pdf` is the phase-1 synthetic mixed-report file (text + photo + vector,
415,243 bytes). The `*.pdf` outputs were produced by this branch's
HyperCompress engine (`--preset <name>`) on 2026-12-12.

| Preset   | Output bytes | % smaller |
|----------|-------------:|----------:|
| low      |      143,155 |      65.5 |
| medium   |       68,097 |      83.6 |
| high     |        8,712 |      97.9 |
| lossless |      297,756 |      28.3 |

Corpus medians for this engine (25-file phase-1 corpus, all-25 / image-12):
low 59.78 / 72.61, medium 83.60 / 88.75, high 92.87 / 97.90,
lossless 33.95 / 31.15 (pixdiff exactly 0). See the phase report for
gate-by-gate PASS/FAIL against ACCEPTANCE.md.
