# eb16: EPUB collections and page-list become PDF series/labels

Both EPUBs are EPUBCheck-clean under the EPUB 3.3 rules (0 fatals / 0 errors / 0 warnings).
Regenerate them with `make_synth.py` in this directory. `expected-*.pdf` are the conversions
of the EPUBs by the converter at this commit.

## ltr-series.epub → expected-ltr.pdf (6 pages)

Package metadata carries two `belongs-to-collection` refinements: *Chronicles of the Ninth
Tide* with a `group-position` of 2 refining it, and the unpositioned *Mariner Shortlist 2027*.
The nav document has a two-level `toc` and a `page-list` (`Cover, i, ii, 1, 2, 3`) pointing at
`epub:type="pagebreak"` spans spread over the cover, preface and chapter pages.

Expected PDF:

- Outline: `Chronicles of the Ninth Tide — Book 2` at level 1 (page 4), grouping the toc
  entries one level deeper than the nav document nests them (`Part One: Departure` /
  `Alpha Section` on page 4, `Part Two: Return` on page 6; 1-based).
- Info: Subject `Chronicles of the Ninth Tide — Book 2; Mariner Shortlist 2027`,
  Keywords `Chronicles of the Ninth Tide, Mariner Shortlist 2027`.
- `/PageLabels`: `0 → /P (Cover)`, `1 → /S /r /St 1`, `3 → /S /D /St 1` — viewer labels
  `Cover, i, ii, 1, 2, 3` on pages 1–6. Printed pages 2 and 3 share the arabic range because
  they reflow onto the two pages right after printed page 1.

## rtl-series.epub → expected-rtl.pdf (3 pages)

`page-progression-direction="rtl"` spine, `dir="rtl"` Hebrew chapters, one Hebrew collection
(מסעות היבשה, group-position 3) and a page-list whose labels are Arabic-Indic digits
(١, ٢, ٣) — not a PDF numbering style.

Expected PDF:

- `/ViewerPreferences /Direction /R2L`.
- Outline: `מסעות היבשה — Book 3` at level 1 grouping the two part entries.
- Info Subject `מסעות היבשה — Book 3`, Keywords `מסעות היבשה`.
- `/PageLabels` prefix ranges giving viewer labels `١, ٢, ٣` on pages 1–3.

The same behaviours are covered in code by `EpubToPdfTest`:
`collectionsGroupTheOutlineAndThePageListLabelsThePages` and
`rtlSpineSetsRightToLeftProgressionAndPrefixLabels` (plus the page-list assertions added to
`navigationDocumentBecomesThePdfOutline`).
