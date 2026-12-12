Salvage page-order fixture (synthesized; construction mirrors
DamagedPdfLoadingTest.salvagedPagesKeepTheOrderOfThePageTreeNotScanOrder).

input.pdf: xref-less salvage-forced PDF. Page tree /Kids order is Charlie(6), Alpha(2),
Bravo(4) while file/object-number scan order is Alpha, Bravo, Charlie.

Bug: Salvage collected pages in scan order, so salvaged documents read pages in the
wrong order. Fix: Salvage walks the page tree /Kids for order (exact-cover only).

output.txt: produced by the fixed converter (pdf -> txt): Charlie, Alpha, Bravo.
