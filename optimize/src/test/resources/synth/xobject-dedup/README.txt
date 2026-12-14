Duplicate image XObject storage dedup fixture.

input.pdf
One page drawing ten image XObjects (Im1 to Im10). Every one is a
separate stream object with the same FlateDecode bytes for a 64x64
DeviceRGB gradient (123390 bytes in total, 10 image objects). The
copies differ only in dictionary entry order, in long versus
abbreviated image keys (/Width versus /W, /ColorSpace versus
/CS/RGB, /BitsPerComponent versus /BPC), and in one explicit
/Interpolate false, which is the default value.

output.pdf
The same page after optimization (1011 bytes). All ten Do names
refer to the single stored image object, whose decoded pixels are
unchanged. Before the fix this input kept up to five stored copies,
one per dictionary spelling; byte-identical dictionaries already
merged.

Regenerate and check:
  office-convert input.pdf --optimize -o output.pdf
  qpdf --check output.pdf

The matching in-code tests are XObjectDedupTest: permuted dictionary
order, abbreviated keys, an abbreviated filter with abbreviated
decode parameters, a near-duplicate colour space control that must
stay separate, and a soft mask control where only images sharing
the same mask merge.
