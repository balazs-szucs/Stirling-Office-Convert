# Architecture

How the modules fit together, and the gates that keep the shape true. The
layering rule: a module may depend only on lower layers, nothing low-level
knows about a frontend, and an unregistered module is a violation.

## Layers

Enforced by `./gradlew verifyLayering` (registered in the root
`build.gradle.kts`, run by every subproject `check`). The task reads the real
project dependencies, so a new edge fails until it is registered here on
purpose.

| Layer | Modules | Rule |
|---|---|---|
| L0 standalone | `core` | Depends on no other module. PDF parsing (PDFBox), extraction, fonts, memory admission (`Admission`) and stream guards live here. |
| L1 | `legacy`, `lineart`, `optimize` | May depend on L0 only. |
| L2 | `topdf` | May depend on L0 (`core`) only. Office-to-PDF writers (POI, HTML, spreadsheets). |
| L3 | `pdfa` | May depend on L0, plus the one whitelisted sideways edge `pdfa -> topdf` (PDF/A conversion reuses the topdf flattening pipeline). |
| Facade | `cli`, `app` | May depend on any module. `cli` is the command-line entry point; `app` is the local test app. They hold no conversion logic of their own. |

The sideways edge is a deliberate, named exception, not a precedent: a
second feature-to-feature edge needs its own entry and a reason in this
file.

## Invariants worth keeping

- **Core never depends on a frontend or a feature module.** `core` builds
  from PDFBox plus its own code; `topdf` is the only module pulling POI.
- **Limits are defaults, not opt-ins.** Every input-derived size is bounded
  in `core` (see [limits.md](limits.md)): decoded streams and pictures,
  content operators per page, XML depth and element counts, package entry
  counts and inflation ratios, with one JVM-wide memory-admission gate
  (`Admission`) shared by both conversion directions.
- **Hostile input is a test corpus, not an exception path.** The Jazzer
  fuzz target in `core` (`PdfFuzzTest`) replays its corpus under `check`;
  a finding becomes a committed regression input.
- **No module reaches the network or runs scripts.** `topdf`'s
  `networkScan` check task enforces this over the compiled classes of
  `core`, `legacy`, `pdfa`, `lineart`, `cli`, `app` and `optimize`.

## Where this is weaker

Recorded honestly:

- There is no external-oracle gate in CI: no `pdftotext` word-F1 /
  reading-order score and no Poppler pixel-disagreement score over a pinned
  corpus (no text-oracle / render-oracle gate with a corpus pinned by
  commit and SHA-256, failing when required oracles are missing).
  Conversions are checked against golden fixtures and round trips here,
  not against an independent engine.
- There is no parity checklist whose shipped claims must cite a real test
  (no parity gate over `parity/acrobat-features.toml`).
- JPDFium (the sibling library) is further ahead on oracle corpora
  (pdf.js corpus, Ghent V50, veraPDF gates) and native fuzzing; SOC's fuzz
  target replays but is not run as a scheduled fuzzer in CI.
