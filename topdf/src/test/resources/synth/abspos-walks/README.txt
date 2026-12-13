Absolutely-positioned boxes under deep plain chains: containing-block resolution.

input.html holds three markers, each ten plain divs below its containing block:
  DeepRel  - under a position:relative ancestor (left:30pt;top:40pt)
  DeepTrf  - under a transform:translate(20pt,10pt) ancestor (left:50pt;top:60pt)
  DeepRoot - under no positioned ancestor, so the page area (left:100pt;top:150pt)
FlowEnd is the in-flow text after all three.

output.pdf is the converter output for input.html. Page text positions
(pdftotext -bbox, points from the page top-left, glyph tops) are identical
before and after the containing-block memoisation, and the page content
stream is byte-identical:
  FlowEnd   x=40.0  y=42.839
  DeepRel   x=50.0  y=61.839
  DeepTrf   x=90.0  y=92.839
  DeepRoot  x=140.0 y=182.839

The same shapes are asserted in AbsposWalksTest (deep relative chain, no
positioned ancestor, transformed ancestor, plus the one-pass visit counter
and the width-relative text-indent fallback).
