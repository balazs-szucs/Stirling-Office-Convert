# Oracle gate (external-oracle CI check)

Existing CI proves the converter agrees with its own tests. The oracle gate
proves independent tools can read what the converter writes and recover the
same text. It is additive: `.github/workflows/oracle.yml` plus
`.github/scripts/oracle-gate.sh`; no existing workflow is modified.

## What it checks

For each fixture PDF (two generated in-script, plus any under `--fixtures`):

| Direction | Oracle check |
|---|---|
| PDF → TXT | Bag-of-words text recall of SOC's `.txt` vs `mutool draw -F txt` ≥ threshold (`0.80` default) |
| PDF → DOCX | `.docx` is a sound zip with well-formed `word/document.xml`, and its text recall vs MuPDF ≥ threshold |
| TXT → PDF (generated fixture) | `qpdf --check` clean on SOC's PDF; MuPDF recovers the source words |
| PDF → PDF/A 2b (generated fixture) | `qpdf --check` clean on SOC's PDF/A; MuPDF text recall vs source ≥ threshold |

- A missing `mutool`/`qpdf` **fails** the gate (`ORACLE_REQUIRED=1` is the
  default). Skipping is only possible explicitly with
  `--allow-missing-oracles`, which prints that it skipped. Silent skips are
  the failure mode this gate prevents.
- `qpdf --check` on *input* fixtures is informational only: intentionally
  corrupt synth inputs (salvage tests) are expected to fail qpdf. Only PDFs
  the converter *writes* must be qpdf-clean.
- If MuPDF extracts no text from an input but SOC produces output (salvage
  beyond the oracle), the fixture reports `WARN`, not `FAIL`.
- LibreOffice re-opening SOC `.docx` outputs is opt-in
  (`--with-libreoffice` / `ORACLE_WITH_LIBREOFFICE=1`) and advisory only:
  LibreOffice is heavy, is not installed by the workflow, and its absence
  never fails the gate.

Verdicts per check: `PASS`, `FAIL`, `XFAIL`, `XPASS`, `WARN`, `SKIP`. The job
fails iff any `FAIL` is recorded. Reports (summary + failing artifacts) land
in `build/oracle-report/` and are uploaded as the `oracle-report` artifact.

Recall is bag-of-words (order-insensitive). A dual score with a
reading-order metric is a possible follow-up; v1 deliberately keeps one
simple, explainable threshold. To tune: `--min-recall 0.90` or
`ORACLE_MIN_RECALL`.

## Run it locally

```bash
# macOS:  brew install mupdf qpdf        Ubuntu: sudo apt-get install -y mupdf-tools qpdf
./gradlew :cli:jar --no-daemon          # or let the script build it if missing
.github/scripts/oracle-gate.sh

# Against an external synth-fixture tree (PDFs up to depth 2):
.github/scripts/oracle-gate.sh --fixtures path/to/synth-fixtures
ORACLE_WITH_LIBREOFFICE=1 .github/scripts/oracle-gate.sh   # also re-open docx in soffice
.github/scripts/oracle-gate.sh --help                      # all options/env vars
```

Exit status: `0` pass, `1` oracle disagreement or missing required oracle,
`2` usage error. Runtime is dominated by the one-time jar build; the gate
itself (generated fixtures) takes about a minute.

## Expected failures (`oracle-known-failures.txt`)

Some synth fixtures reproduce bugs that are fixed on branches but not yet on
`main`. Put `<basename> <reason...>` (one per line) in
`oracle-known-failures.txt` inside the fixtures dir; those fixtures report
`XFAIL` instead of failing the gate, and `XPASS` (with a reminder to remove
the line) once the fix lands. Generated fixtures are never eligible.

## Enabling / disabling

Merging `.github/workflows/oracle.yml` enables it automatically on pull
requests, pushes to `main`, a weekly schedule, and manual dispatch, no
secrets or repository settings are involved. To disable, remove that one
workflow file; the script remains usable locally.

## Limitations

- Generated fixtures use base-14 Helvetica text only; they catch output
  corruption and text loss, not layout/rendering fidelity (that needs a
  pixel metric against a renderer, a separate follow-up).
- No per-conversion timeout wrapper in the script; the CLI's own
  `--timeout` defaults apply where they exist. The workflow job timeout
  (15 min) is the backstop, with typical wall time well under 10 minutes.
