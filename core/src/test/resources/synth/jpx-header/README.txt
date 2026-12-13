Synthetic JPX header fixture.

input.pdf has 3 pages. Every page draws the same shared JPXDecode
image (6x4, 3 components, DeviceRGB). Page 3 also draws a distinct
JPXDecode image (4x3, 1 component, DeviceGray) once.

Both codestreams were encoded losslessly (exact options) from the
pixel patterns in output.txt with the in-tree JPEG 2000 encoder, so
decoding reproduces those pixels exactly. The shared image uses
r=30*x+10*y, g=5*x+50*y, b=200-10*x-20*y. The distinct image uses
grey=40*x+30*y.

JpxHeaderCacheTest loads this file and asserts, per ImageBudget
consumer round (affordable, fitted, codedBytes, maskedRenderBytes)
repeated over all pages: codedBytes 72 for the shared image and 12
for the distinct image, decoded shared pixels equal to output.txt,
and exactly 2 header parses in total (1 per distinct stream object,
regardless of pages or consumer rounds). A parse is one stream
header read (up to JPX_HEADER_SCAN bytes through any pre-JPX
filters) plus palette and size parsing in ImageBudget.
