# epub-page-rules

Input: one-chapter EPUB whose chapter `<style>` carries the paged-media rules
(`@page{size:300pt 300pt;margin:20pt}`, `@page wide{size:600pt 300pt;margin:10pt}`
with `.wide{page:wide}`, `@media print` / `@media screen` display rules).

Expected (`fixed-output.pdf`, produced by the fixed converter): page 1 is
300x300pt, the print-only break starts page 2, and the wide named page is
600x300pt at a 10pt margin. Before the fix the `<style>` `@page` rules were
dropped during EPUB chapter scoping and every page came out A4; the same rules
in a style sheet linked by every chapter already applied.

Covered in code by `EpubToPdfTest.aBookThatSizesItsOwnPaperInAChapterStyleKeepsItsPaper`
and `EpubToPdfTest.aNamedPageInAChapterStyleSizesItsPage`.
