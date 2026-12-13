# RTF character expansion (`\expnd`/`\expndtw`) and kerning (`\kerning`)

Open `input.rtf`: one paragraph per case, each with a plain label and one
formatted run. Open `expected.txt`: the DOCX run properties those runs must
produce (`w:spacing` in twips, `w:kern` in half-points), and the tokens the
core RTF writer must emit for tracked runs in the other direction. Open
`output.rtf`: a complete RTF file as the core writer emits it for a tracked,
kerning-enabled document, for eyeballing against `expected.txt`.

Units (RTF Specification): `\expndN` is character expansion in
quarter-points (negative condenses), `\expndtwN` is the same quantity in
twips, and writers should emit both for backward compatibility — quarter
points first, twips last, so last-wins readers keep the finer value.
`\kerningN` is the font-size threshold in half-points at and above which
character pairs are kerned; `\kerning0` turns kerning off.

Cases pinned by the tests: both-words tracked text in either order, a
quarter-points-only run, the MacWord 5 negative encoding (57–63 for −7..−1
quarter-points), a kerning threshold met and not met by the run size,
kerning switched off, and an overflowing `\expnd` parameter clamped instead
of wrapping.
