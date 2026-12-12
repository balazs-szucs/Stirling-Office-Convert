# layered-backgrounds fixture

`input.html`: five stacked boxes exercising multiple background layers,
first layer on top:

- A: opaque red gradient over opaque blue over a green colour.
- B: translucent blue (0.6) over a yellow-to-orange linear gradient, on red.
- C: translucent blue (0.6) alone over a red colour.
- D: B written as the `background` shorthand, colour in the last layer.
- E: B on an absolutely positioned box.

`fixed-output.pdf`: this renderer's output after the fix.

Expected (Chrome print-to-PDF, centre of each box, measured with
`--headless --print-to-pdf`): A is red (255,0,0); B and D and E are
(101,76,153) — blue at 0.6 over the mid yellow-orange; C is (101,0,153) —
blue at 0.6 over the red colour beneath every layer. Before the fix only
the last gradient token survived, flattened opaque, so A came out blue
and the translucent layers vanished.

Covered by `HtmlLayoutTest.layeredBackgroundsPaintTheFirstLayerOnTop`,
`translucentLayerCompositesOverTheLayerBeneath`,
`translucentLayerShowsTheBackgroundColourThroughIt`,
`translucentLayerWithoutAColourShowsThePageThroughIt`,
`layeredBackgroundsInTheShorthandComposite` and
`layeredBackgroundsOnAPositionedBoxComposite`.

Not covered: conic and repeating gradients (see the exp-html conic branch),
url() layers interleaved with gradients (only the first url is kept, and a
gradient next to a url keeps its existing paint order), and per-layer
position/size/repeat.
