Lab LUT fixture: JPX Lab gradient image.

input.pdf shows one 96x64 JPXDecode image XObject (Im1). Its JP2 codestream
was encoded losslessly with enumerated colour space 14 (Lab) and 8-bit
components. Component samples are a gradient: L rises with x, a rises with x,
b rises with y, with black Lab samples (0, 128, 96) at the left corners and
white Lab samples (255, 128, 96) at the right corners. The offsets 128 and 96
are the default Lab offsets for 8-bit components in Conversions.lab.

output.png is that image decoded by the core JPX decoder
(JpxDecoder.decode(...).toBufferedImage()), which is the Lab conversion
path optimised with the gamma table. It is the expected pixel output for
that decoder; other renderers may round Lab differently.

LabLutTest.trioPdfJpxLabImageDecodesToOutputPng extracts the JPXDecode
stream from input.pdf, decodes it, and asserts pixel equality with
output.png, including the black and white corners.
