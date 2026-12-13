tblstylepr fixture (branch fix/fd234-tblstylepr)

input.docx  - two 3-column tables using one custom table style whose
              tblStylePr branches define a shaded bold header row
              (firstRow 203764, white bold text), a shaded italic last
              row (BFBFBF), a bold first column (C6EFCE), a shaded last
              column (FFD966), and horizontal banding (band1Horz
              D9E1F2 with blue text, band2Horz FCE4D6). The style
              declares tblStyleRowBandSize and tblStyleColBandSize of 1.
              Table 1 carries an explicit tblLook with every region on
              and vertical banding off. Table 2 has no tblLook at all.
output.pdf  - this renderer's output for input.docx

Expected rendering:

Table 1: header row dark blue with bold white text; body row 1 is
band1 (light blue, blue text) with a green bold first cell and a
yellow last cell; body row 2 is band2 (pale orange) the same way;
last row grey and italic across all columns.

Table 2: Word reads a missing tblLook as 04A0, so the header row,
first column and horizontal banding apply, but the last row and last
column do not. Its header is dark, its first column green, row 1
band1 across columns 2 and 3, row 2 band2.

Regenerate output.pdf by converting input.docx with the cli module
(:cli:run). Automated assertions are in DocxTableStylePrTest.
