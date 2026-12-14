Synth trio for Downsample decode-once optimisation (optimize, Images(150, 0.7)).

input.pdf (11 pages, generated in Java with PDFBox):
  p0-p1  one shared 1200x1200 JPEG XObject drawn 144pt and 288pt
         (multi-placement: sized for the largest placement, decoded once)
  p2-p4  three distinct 1200x1200 JPEG XObjects with identical samples,
         each drawn 144pt (duplicate content: decoded and prepared once)
  p5     300x300 Lab image, white point D65 (unfaithful decode: kept)
  p6     300x300 Lab image, white point D50 (faithful: resampled)
  p7     600x600 JPEG under a CMYK ICC profile declaring /N 3
         (ICC mismatch: kept untouched)
  p8     the same JPEG samples under a faithful sRGB ICC profile
         (converted and resampled)
  p9-p10 one shared 600x600 JPX image drawn 72pt and 288pt
         (JPX header read once for all placements)

output.pdf is PdfOptimizer.optimize(input.pdf, Images(150, 0.7)) with the
decode-once caches: p0/p1 are 600x600, p2-p4 are 300x300, p5 stays Lab
300x300, p6 is 150x150, p7 stays ICCBased 600x600, p8 is 300x300, and
p9/p10 stay 600x600. Verified with qpdf --check and an image census;
the optimised bytes are identical to the pre-cache optimiser run on the
same input (see the fd112 report).
