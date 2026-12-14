AcroForm orphan-field pruning (:optimize, FD265)
==================================================

input.pdf   Hand-written 2-page form (23,935 bytes), built object by object.
output.pdf  input.pdf after PdfOptimizer.optimize(..., alwaysRewrite(true))
            with orphan-field pruning (1,214 bytes). Without pruning the
            same input optimizes to 9,862 bytes with every field kept.

Fields in /AcroForm /Fields of input.pdf:

  live           Tx, widget kid is an annotation of page 1     -> kept
  live2          Tx, widget kid is an annotation of page 2     -> kept
  mergedlive     Tx, the field itself is page 1's widget       -> kept
  hiddenlive     Tx, widget kid on page 1 with /F 2 (hidden)   -> kept
  group.live     Tx under intermediate field "group", widget
                 kid is an annotation of page 1                -> kept
  group.orphan   Tx under "group", widget kid on no page       -> PRUNED
  orphan         Tx, widget kid on no page                     -> PRUNED
  orphanmerged   Tx + /Subtype/Widget, the field itself is on
                 no page                                       -> PRUNED
  orphanpage     Tx, widget kid annotated only on a page object
                 that is not in the page tree                  -> PRUNED
  nowidget       Tx with a value but no widget at all          -> kept
                 (conservative: widgetless values stay readable)
  sigfield       /FT/Sig with no widget                        -> kept

Also in input.pdf, not listed in /Fields: field "parentonly", whose widget
IS an annotation of page 1 (/Parent points at the field). It is kept: a
field named only through a page widget's /Parent chain is never pruned.

Pruning rule (Cleanup.withoutOrphanAcroFormFields): an entry is dropped
from /Fields (or from a parent field's /Kids) only when its whole subtree
has widget annotations and none of them is an annotation of a page in the
page tree, the page tree and every page's /Annots can be followed exactly,
and the subtree's reference counts match the places the walk accounts for
(parent array, widget /Parent pointers, page /Annots). The pass bails out
entirely for XFA forms and documents with a JavaScript name tree, and keeps
any subtree that contains a signature field, additional actions (/AA), a
shared/duplicated field or widget node, or unexplained references.
