# xlsx-cf: many conditional-format rules over one range (XLSX->PDF)

Human-openable repro for evaluating many conditional-format rules that share
one sqref. Sheet `S` holds a 60x4 numeric grid (B2:E61, values
`(row*7 + col*131) mod 1000`) under 123 rules, all with sqref `B2:E61`:

- 120 `cellIs greaterThan` rules (priorities 1-120, thresholds `(i*37) mod 1000`,
  dxfs alternating pink/green fills) in one `conditionalFormatting` element;
- one `colorScale` rule (priority 121, min red F8696B to max green 63BE7B);
- one `dataBar` rule (priority 122);
- one `iconSet` rule (priority 123, percent 0/33/67),

the last three in separate `conditionalFormatting` elements over the same
sqref, as Excel commonly writes them.

## Files

- `input.xlsx`: generated in code with the RawXlsx test builder (styles and
  sheet XML inline, no external producer).
- `output.pdf`: Stirling Office Convert XLSX->PDF output with the shared-range
  cache. Pre-fix output on origin/main is pixel-identical (all page pixmaps
  and text hashes match; only the PDF creation-date/ID differ).

## What to check

`CfRangeCacheTest.manyRulesSharingOneRangeBuildAndSortItOnce` asserts the
range is collected from the grid once and its numbers sorted once
(`Overlays.rangeBuilds == 1`, `rangeSorts == 1`) instead of once per rule
(123 builds, 3 sorts before the fix), and
`overlappingRangesKeepPriorityPrecedence` /
`textRulesSharingARangeApplyInPriorityOrder` lock the rendered colours under
overlapping ranges and shared text ranges.
