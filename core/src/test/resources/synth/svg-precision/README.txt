synth/svg-precision — FD269 PDF-to-SVG coordinate precision
============================================================

input.pdf   Generated vector-dense page (612x792 pt, seed 42): 160 bezier/line
            paths with irrational coordinates, 12 paths under rotated/scaled
            CTMs, 48 short rotated text runs, 8 placements of one 160x120
            image, 3 axial + 3 radial gradient fills. 19,067 bytes.
output.svg  PdfToSvg.convert(input.pdf) with the FD269 precision fix.
            63,385 bytes (pre-fix output for the same input: 63,679 bytes).

What the probe found (larger dense page, 600 paths / 240 text runs / 24 image
placements / 12 gradients, 165,456 bytes pre-fix):

* Path data was NOT full float precision: every path number already had at
  most 2 decimals with trailing zeros stripped (PageSvg Out decimals=2,
  Num.append trims). Emitting paths at 3/4/6 decimals would grow the file by
  roughly +3.9% / +7.4% / +14.4% (modelled from the emitted digit counts);
  1 decimal would save 4.78% but rendered worse (below), so paths stay at 2.
* The remaining fixed-place emitters were transform matrices (linear entries
  at 5 decimal places, translations at 3) and gradient stop offsets (5).
  Fixed places are the wrong shape for matrix entries: 0.33333 wastes a
  character, while a 1/4000 image scale at 3 places loses a tenth of the
  picture. Num.matrix now uses 4 significant figures for the linear part
  (error within half an ulp of the fourth digit at any magnitude,
trailing zeros stripped) and
  2 places for translations; Shades stop offsets use 4 significant figures.
* Deliberately unchanged: path/text/clip coordinates (2 places), gradient
  coordinates (4 places, pre-transform shading space), tiling-pattern space
  (4 places), opacities and stroke widths (3 places), transfer tables
  (4 places). Their counts are low or their units are pre-transform.

Sizes (probe page): 165,456 -> 164,000 bytes (-0.88%). Trio page:
63,679 -> 63,385 bytes (-0.46%); the share grows with text-run/image density.

Rendered delta at 150 dpi (rsvg-convert -d 150 -p 150, baseline vs fixed):
  probe page: max channel diff 15/255, mean |diff| 0.029,
              54 of 2,103,750 pixels (0.0026%) differ by >8, none by >32.
  trio page:  max channel diff 15/255, mean |diff| 0.0085,
              19 of 2,103,750 pixels (0.0009%) differ by >8, none by >32.
Rejected candidates on the probe page: matrix linear at 3 places
(max 41, 0.31% of pixels >8) and paths at 1 place (max 51, 2.37% >8,
mean |diff| 0.36). Analytic bound at 150 dpi (1 px = 0.48 pt), computed per matrix at the
extent it maps in the element carrying it (text run length, gradient
coordinates, image pixel size, transformed-path coordinates): path and
translation rounding <= 0.005 pt; sig-fig rounding <= half an ulp of the
fourth digit (<= 5e-5 absolute for the sub-unit text/image entries, unit
gradient-flip entries are exact). Worst case over both fixtures stays
under the 0.48 pt pixel; the rendered diffs above are far smaller.
(In general 4 sig figs bound relative error at 5e-4.)

Guard found while probing: a stop offset of 3.18e-8 (floating residue of 0)
must print as "0", not "0.0000000318"; magnitudes below 1e-6 fall back to
the plain five-place form in Num.appendSig.
