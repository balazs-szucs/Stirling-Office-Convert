FD292 synth trio: bloated ICC profiles in an :optimize input
=============================================================

input.pdf  (hand-built, NOT optimizer output; do not regenerate with the optimizer)
  One page, three filled rectangles:
    CS1 = [/ICCBased 5 0 R]   CMYK LUT profile, bloated
    CS2 = [/ICCBased 6 0 R]   same A2B0/wtpt, different bloated desc/cprt/custom filler
    CS3 = [/ICCBased 7 0 R]   RGB matrix/TRC profile, bloated desc/cprt, NO lookup table
  The catalog also has an OutputIntent whose DestOutputProfile is stream 5.
  The LUT profile is PDFBox's CGATS001Compat-v2-micro.icc (wtpt + a real mft2 A2B0 table)
  rebuilt with large extra tags: desc (~6 KB), cprt (~3 KB), targ (~4 KB) and two private
  text tags XXXX/ZZZZ (~5 KB and ~4 KB). Decoded sizes 30,721 and 28,421 bytes: ~59 KB of
  the 65,285-byte file. The two copies differ in desc/cprt filler and in the tags that
  trimming drops. Streams are stored uncompressed so the bloat is plain to see.

output.pdf (PdfOptimizer.optimize(input.pdf, output.pdf) with default options, 44,106 bytes)
  Stream 5 is the OutputIntent DestOutputProfile, so it is skipped entirely and kept
  byte for byte (30,721 decoded bytes, targ/XXXX/ZZZZ and all). The other LUT profile
  (stream 6) is trimmed to 16,676 decoded bytes, keeping desc/cprt/wtpt/A2B0. The two
  LUT profiles therefore stay separate streams. The matrix profile is stored again with
  its decoded bytes unchanged: without a LUT tag its XYZ/TRC tags are the transform, so
  the risk gate leaves it alone. Rendering is pixel-identical (Pages.assertSameRendering
  in IccTrimTest); the kept tag payloads are byte-identical to the input's.

Kept/dropped ICC tags (see IccTrim):
  Kept byte for byte: A2B0 A2B1 A2B2 B2A0 B2A1 B2A2 "mAB " "mBA " (the LUT transforms),
  gamt, pre0-pre3, rXYZ gXYZ bXYZ, wtpt bkpt, rTRC gTRC bTRC kTRC, chad, chrm, clro,
  clrt, ndin, vcgt, desc, cprt.
  Dropped from LUT profiles only: targ, meta, tech and every other tag, including
  private/custom ones (here XXXX and ZZZZ). The header is kept except that the size is
  recomputed and the profile ID is zeroed (it was an MD5 of the old contents).
  Profiles with no LUT tag, malformed profiles, OutputIntent DestOutputProfiles, and
  (when keepPrivateData is set) all profiles are left exactly as they were. Identical
  trimmed profiles whose stream dictionaries differ (e.g. a different /Alternate) are
  not merged.

Regenerating input.pdf: rebuild the CGATS profile with the bloated tags above, add the
matrix control profile, and write the eight objects with a correct xref (a short script;
the structure is the one described here). Regenerating output.pdf: run the optimizer on
input.pdf with default options. IccTrimTest checks both files against these properties
rather than byte-for-byte, so a future optimizer change shows up as a property failure
here, not as a mysterious fixture mismatch.
