input.pdf: minimized fuzz repro (pdfmut2-4300208). The page object
header is broken ("{ 0 obj"), so salvage finds no usable page.
output.txt: CLI --optimize result on this branch: it fails (exit 1)
with "could not be repaired" and writes no pageless PDF.
Regression test: RepairTest.salvageThatFindsNoUsablePageDoesNotEmitPagelessPdf
