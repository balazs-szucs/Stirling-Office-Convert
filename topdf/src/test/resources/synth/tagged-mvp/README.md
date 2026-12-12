# tagged-mvp synth fixture

`input.html` converted with structuring on (`OfficeToPdf.Options.structuring(true)`, the opt-in
tagged-PDF slice 1) to `output.pdf`, generated headless by this branch's build.

Expected structure of `output.pdf` (verified by `A11yTaggedMvpTest` and by inspection):

- Catalog `/StructTreeRoot` + `/MarkInfo << /Marked true >>`; page `/StructParents 0`, `/Tabs /S`.
- Tree: `H1` ("Main Heading") · `P` (intro paragraph) with child `Link`, which carries an `MCR`
  (MCID 2) and an `OBJR` whose `/Obj` is the link annotation (annotation `/StructParent 1`) ·
  `P` (picture paragraph) with child `Figure` carrying `/Alt (A red square photograph)`.
- `ParentTree`: key 0 → [H1, P, Link, P, Figure] for MCIDs 0–4; key 1 → Link.
- Content stream: `/H1 <</MCID 0>> BDC`, `/P`/`/Link`/`/Figure` BDC sequences, and `/Artifact BMC`
  around everything else: the page background, the intro paragraph's border/shading chrome, and
  the paragraph box decorations.

Notes on the fixture shape: a block-level `background`/`border` on the wrapper `div` becomes a
single-cell table in the intermediate DOCX, and table-cell paragraphs are excluded from slice 1
tagging, so the visible chrome sits on the intro paragraph instead (its box decorations paint as
artifacts). The `h1` keeps its `Heading1` style (with `outlineLvl`) only outside table cells.

Regenerate: convert `input.html` with `Options.defaults().structuring(true)` (headless).
