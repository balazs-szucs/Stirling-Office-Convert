Pie chart data labels where <c:dLbls> shows category name and percentage
and writes no <c:separator> (as python-pptx and other generators emit).

Open input.pptx: one pie chart titled PieLabelsXYZ, slices SliceAlpha 50,
SliceBeta 30, SliceGamma 20.

Open output.pdf (this converter, after the pie-label-separator fix): each
slice label is stacked on two lines inside its slice, e.g. "SliceAlpha"
over "50%".
Open LO.pdf (LibreOffice 26.8): same stacked layout.

Before the fix each label was one line joined with "; "
("SliceAlpha; 50%"), overflowing its slice and, for SliceAlpha, the pie.
Explicit <c:separator> values in a file are unchanged by the fix.
