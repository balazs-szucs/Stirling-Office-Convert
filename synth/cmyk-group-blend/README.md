# DeviceCMYK transparency-group blend probe

Blue fills on white, each under a luminosity soft mask whose transparency
group colour space is `/DeviceCMYK`:

- left half: mask paints `0 0 0 0.5 k` — device grey 0.5, so the blue is
  drawn half see-through over white;
- right half: mask paints `0 0 0 1 k` — device grey 0, so the blue is
  fully masked out and the white page shows through.

Per ISO 32000-2 §11.5.3 the luminosity derivation for a device colour uses
`Y = 1 − min(1, 0.3·C + 0.59·M + 0.11·Y + K)` with no colour calibration.
Rendering the mask group through a CMYK ICC profile instead turns 100% K
into a dark grey, so blue leaks through where the mask should be fully
black (and 50% K lands off-tone).

Expected centre pixels:

| sample | Ghostscript | MuPDF |
| --- | --- | --- |
| left (100,100) | (128,128,255) | (126,126,255) |
| right (300,100) | (255,255,255) | (255,255,255) |

Regenerate with `python3 gen_probe.py input.pdf`, then render the oracles
with `gs -sDEVICE=pngalpha -r72` and `mutool draw -r 72`.

The regression test is
`GuardedRendererTest.aDeviceCmykLuminosityMaskKeepsItsDeviceTone`, which
builds the same page programmatically (`CmykGroupPages`) and renders it
through `GuardedRenderer`.
