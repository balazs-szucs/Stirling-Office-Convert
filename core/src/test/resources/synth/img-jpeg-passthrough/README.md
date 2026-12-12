# img-jpeg-passthrough fixture
`input.svg`: SVG with an inline RGB JPEG dressed with a TEM marker and fill bytes before SOF.
`output.pdf`: produced by this branch CLI jar converting `input.svg` to PDF.
Expected: the JPEG passes the hardened header walk and the image and label appear in the PDF.
Covered by `PicturesJpegPassthroughTest` and `JpxExternalFilesTest`.
