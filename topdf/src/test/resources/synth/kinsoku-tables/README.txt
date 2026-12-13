kinsoku-tables -- CJK kinsoku table completeness (synth trio for FD665)
========================================================================

input.html   Narrow (100px at 20px font, 30px for the last three) Japanese
             paragraphs. Each non-starter paragraph puts a candidate character
             after five full-width ideographs, so it would start a wrapped
             line if FD493's tables (plus the FD665 additions) allowed a
             break before it; the opening paragraphs put the bracket where
             it would end a line. Paragraphs, in order:
             small ke/iteration ゕゖ〻, closing double prime 〞, dividing
             punctuation ‼⁇⁈⁉, small forms ﹔﹕﹖﹗﹚﹜﹞, vertical forms
             ︐︑︒︓︔︕︖︘︙︶︸︺︼︾﹀﹂﹄﹈, hyphen class ‐–゠〜, inseparable
             lower half 〵 (non-starters), then vertical/small openings
             ︗︵︷︹︻︽︿﹁﹃﹇﹙﹛﹝, then the controls ～ — 〳 ﹑ (Chrome allows
             a break before every control under strict, normal and loose),
             then three 30px paragraphs whose first unbreakable pair is
             wider than the line (あゕ, あ〜, ﹁あ).

output.pdf   This converter's HTML->PDF output for input.html after the
             FD665 fix (regenerate with the :cli jar; re-runs may differ
             only in PDF metadata dates/IDs).

Oracle       Chrome headless, line-break:strict, normal and loose, 20px in
positions    39/59/79/99px boxes, Range rects per character. Every FD665
             addition above was kept off the line head (non-starters) or off
             the line tail (openings) under all three modes, except the
             strict-only Japanese non-starters (ゕゖっー and loose-only 〻),
             which strict/normal-keep but loose releases. The controls
             ～ (U+FF5E), — (U+2014), 〳 (U+3033), ﹑ (U+FE51) and the
             vertical two-dot leader U+FE30 were allowed at a head under
             every mode and stay breakable. Probed 2026-12-13; full table in
             subagents/fd665-kinsokutables/REPORT.md.

Expected     No wrapped line starts with a non-starter and none ends with an
             opening bracket. The 30px pairs overflow their line whole
             instead of being split.
