Synthetic downscale trio for the optimize module.

Files
  input.pdf   Two A4 pages, each drawing one 1200x1200 image at 144x144 pt
              (2 x 2 inch), so 150 dpi targets bring each image to 300x300.
  output.pdf  input.pdf optimized with image settings 150 dpi, quality 0.75
              (the CLI defaults for --optimize --image-dpi 150).
  README.txt  This file.

Scenes
  Page 1 (photo): a synthetic photograph built from smooth colour gradients,
  gaussian blobs, a high-frequency chirp region, a fine diagonal pattern and
  a hard white ring. Embedded as a quality 95 JPEG (4:4:4) DeviceRGB image.
  Page 2 (text): black text lines and a headline on white, a red rectangle,
  a blue ellipse and a diagonal rule. Embedded losslessly as Flate DeviceRGB.

Expected output
  Both pages become 300x300. Page 1 is re-encoded as DCTDecode in an sRGB
  ICCBased space. Page 2 is stored losslessly as an indexed Flate image.
  Sizes on disk: input.pdf 492764 bytes, output.pdf 22566 bytes.

Measured distortion (PSNR of each output image against a Pillow Lanczos
resize of the decoded input image, same 300x300 size):
  Page 1 (photo): 32.94 dB
  Page 2 (text):  33.57 dB

DownscaleQualityTest re-optimizes input.pdf and asserts these bounds (with
margin) plus the 300x300 sizes, and also encodes the same scenes in code to
compare against a Lanczos reference and a bilinear round trip at the same
JPEG quality and comparable stream bytes. PDFs carry creation timestamps,
so regeneration is not byte-identical; the tests assert sizes, filters and
PSNR bounds rather than exact bytes.
