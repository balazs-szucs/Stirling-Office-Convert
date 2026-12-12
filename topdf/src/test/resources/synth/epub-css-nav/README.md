# EPUB fidelity fixture: spine, nav, CSS cascade, fixed layout

Human-openable pair: `input.epub` → `output.pdf` (2 pages, 80×160 mm).
Rebuild the EPUB with `python3 build_fixture.py`; regenerate the PDF by
converting `input.epub` with the `:topdf` converter (headless).

## What to check in output.pdf

| Check | Expected in output.pdf |
|---|---|
| Spine order (manifest order is reversed) | Chapter One (p1) before Chapter Two (p2) |
| Nav document (`linear="no"` in spine) | `NAVLABELALPHA`/`NAVLABELBETA` **absent** — nav is not a chapter |
| Bookmarks | Outline: "Chapter One CH1TOKEN", "Chapter Two CH2TOKEN" (from headings) |
| Fixed layout (`@page{size:80mm 160mm}` in chapter 1's embedded style) | Page size 227×454 pt, not A4 |
| Cascade, chapter 1 (embedded `display:none`, later linked sheet `display:block`) | `CASC1SHOWN` paragraph visible |
| Cascade, chapter 2 (linked `display:block`, later embedded `display:none`) | `CASC2HIDDEN` paragraph **absent** |
| `<link media="screen">` hiding `.scrT` | `SCRSHOWN` visible (print medium must not apply it) |
| `<link media="print">` hiding `.prtT` | `PRTHIDDEN` **absent** |
| `@import 'imp.css'` in main.css hiding `.impT` | `IMPHIDDEN` **absent** |
| Embedded-style `background:url(../images/green.png)` | Green block on page 1 |
| Inline-style `background:url(../images/blue.png)` | Blue block on page 2 |
| `<img src="missing.png" srcset="../images/real.png">` | Orange picture on page 1 (srcset fallback) |
| Inline SVG with rect + text | Red box with `SVGTOKEN` on page 2 |
| Cross-file footnote link | `FOOTNOTETOKEN` note text present; `[1]` link in chapter 1 |

## Before the fix (origin/main)

Spine order and heading bookmarks already worked. The rest did not:
nav labels printed between the chapters, `CASC1SHOWN`/`SCRSHOWN` were
hidden (wrong cascade order, dropped `media=`), `IMPHIDDEN` was visible
(dropped `@import` on the inlined path), both background images and the
srcset picture were missing, and pages were A4 instead of 80×160 mm
(embedded `@page` dropped by chapter scoping).

## Automated coverage

`topdf/src/test/.../EpubToPdfTest.java`: `nonLinearSpineItemsAreNotReadAsChapters`,
`stylesheetOrderAndMediaApplyAsPrinted`, `importedSheetsApplyWhereTheyAreImported`,
`embeddedPageRuleSizesAFixedLayoutBook`,
`embeddedAndInlineBackgroundsResolveInsideTheBook`,
`srcsetSuppliesThePictureWhenSrcIsAbsentFromTheBook`,
`onlyTopLevelPageRulesAreLifted` — all six fail on origin/main.
