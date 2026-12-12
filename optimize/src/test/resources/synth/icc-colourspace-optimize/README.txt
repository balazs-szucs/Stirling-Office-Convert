FD29 synth trio: ICC/CIE colour-space handling in the optimizer (Downsample).
Input (100x100 solid images drawn 24pt, raw samples), 4 pages:
  1 labD65     [/Lab WhitePoint D65] sample (128,138,118)   -> kept after fix
  2 calrgbLin  [/CalRGB D65 Gamma 1 sRGB matrix] (128,64,32) -> kept after fix
  3 iccNlie    ICCBased CMYK profile with /N 3, Alternate DeviceRGB, sample (51,102,204) -> kept after fix
  4 iccAdobe   ICCBased AdobeRGB, /N 3, sample (128,64,32)  -> converted to sRGB, resampled
Pre-fix optimizer rewrote pages 1-3 encoding PDFBox's unfaithful decode as sRGB:
MuPDF render (mutool draw 72dpi, centre) before -> after, dE76: labD65 11.66,
calrgbLin 39.19, iccNlie 68.29 (600x600 probe equivalents; see fd29 REPORT).
Output.pdf is the post-fix optimizer output (--optimize --image-dpi 150):
pages 1-3 keep width/colour space (stream recompression only), page 4 is
resampled with converted pixels. ExtGState /Intent is untouched by Downsample.
