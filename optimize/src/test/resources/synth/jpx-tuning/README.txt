Synthetic trio for JPEG 2000 encode tuning in the :optimize JPX path
(JpxEncoder.encodeAsClose, used by Downsample when an input image is
already JPXDecode).

input.pdf
  One page showing a synthetic 128x128 "screen" image (flat fills,
  sharp-edged rectangles and thin text-like bars, seeded Random(42))
  embedded as a single JPXDecode image encoded at rate(8)
  (8118 bytes of JP2, near-lossless: 70.8 dB / SSIM 0.999997 against
  the source pixels). Drawn at 96pt so the 150 dpi optimizer target
  keeps it at 128x128.

output.pdf
  input.pdf after PdfOptimizer with Images(150, 0.7f). The image is
  re-encoded as JPXDecode at or better than the distortion of the
  JPEG at quality 0.7 used as the internal yardstick. The tuned
  JP2 stream is 1543 bytes (stored Flate-wrapped as 1196 bytes);
  decoded against the source screen it measures 35.50 dB PSNR /
  SSIM 0.9979 (verified identically with this project's decoder
  and with OpenJPEG opj_decompress).

Why this fixture
  Probes of synthetic photo and screen images at JPEG qualities
  0.75/0.9 showed the deepest decomposition (5 levels) is often the
  wrong default: for sharp-edged screen content the packet,
  tag-tree and quantisation overhead of deep wavelet trees buys
  nothing, and shallower trees (down to 0 levels) are smaller at
  equal or better PSNR and SSIM. encodeAsClose now tries the
  deepest effective depth, two levels shallower, and none, keeps
  the smallest copy whose decode-back meets both the PSNR and
  SSIM targets, and steps the quality search downward when the
  first copy already meets the targets or overruns the size cap.
  On this fixture that takes the JP2 stream from 8118 bytes (and
  roughly 2.5-2.6 KB for the old deepest-levels-only search at the
  same yardstick) down to 1543 bytes.

Regeneration
  Deterministic in the image stream: the JP2 bytes above are
  reproduced byte-for-byte by re-optimizing input.pdf (the encoder
  output does not depend on thread count). PDF container bytes
  (document ID, dates) may differ between runs and are not compared.
  JpxTuningTest asserts the JP2 stream of a fresh optimization
  equals the stream in output.pdf, that it stays JPXDecode, and
  that decode-back against the input image beats 33 dB / 0.99 SSIM.
