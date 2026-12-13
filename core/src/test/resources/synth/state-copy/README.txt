State-copy fixture (fd111): q/Q graphics-state handling in GuardedRenderer.

input.pdf is a one-page Letter PDF built in code (PDFBox) with this content:

  q 1 0 0 rg BT /F1 48 Tf 1 0 0 1 36 700 Tm (State) Tj ET Q
  q 0 0 1 rg BT /F1 48 Tf 1 0 0 1 36 620 Tm (Copy) Tj ET Q
  q 100 100 200 200 re W n /Pattern cs /P1 scn 0 0 612 792 re f Q
  q /GS0 gs 0 1 0 rg 350 100 200 200 re f Q
  q 400 400 m 475 550 550 550 550 475 c 550 400 475 350 400 475 c h W n
    1 0 0 rg 350 350 250 250 re f Q
  q 1 0 0 1 20 20 cm /Fm1 Do Q

Resources: /F1 Helvetica (standard 14), /GS0 extended graphics state with
stroking and non-stroking alpha 0.5, /P1 coloured 10x10 tiling pattern
(red 5x5 tile), /Fm1 form with an 80x40 box painting a red 80x40 rect.

output.png is the 612x792 RGB render of input.pdf at scale 1 through
GuardedRenderer. StateCopyRenderTest.fixtureMatchesItsStoredRender compares
a fresh render pixel-for-pixel against it.

Pixel SHA-256 (per-pixel ARGB byte order, as printed during development):
  pre-fix  (origin/main GuardedRenderer): 68c40fc99e9eea12930487b98582239703009a0b7faad45ff53e79fd1a4a9d88
  post-fix (clip collapsed at q):         68c40fc99e9eea12930487b98582239703009a0b7faad45ff53e79fd1a4a9d88

Identical hashes are the point: collapsing the parent clipping path in
Drawer.saveGraphicsState changes only when the same area is computed and
cached, not the pixels.
