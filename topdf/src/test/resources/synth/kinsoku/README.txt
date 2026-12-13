kinsoku -- CJK line-break prohibitions (synth trio for FD493)
=============================================================

input.html   Narrow (100px at 20px font, 30px for the last three) Japanese
             paragraphs. Each 100px paragraph puts a candidate non-starter
             after five full-width ideographs, so it would be the first
             character of a wrapped line if a break before it were allowed;
             the opening-bracket paragraphs instead put the bracket where it
             would be the last character of a line. Paragraphs, in order:
             。 、 っ ー ｰ ｯ ･ ﾞ ㇰ 〛 ﹒ ﹐ ‥ › (non-starters),
             「 〚 ‹ (openings), あx5 + U+3000 + 。, がっこう repeated,
             then controls U+FE51, U+FF66, U+3031 (both oracle renderers
             allow a break before these), then three 30px paragraphs whose
             first unbreakable pair is wider than the line.

output.pdf   This converter's HTML->PDF output for input.html after the
             FD493 fix (regenerate with the KinsokuLineBreakTest HTML case;
             re-runs may differ only in PDF metadata dates/IDs).

Oracle     Chrome with line-break:strict and LibreOffice Writer (DOCX at a
positions  4-char effective measure) both keep every non-starter above
             with its preceding ideograph and move every opening bracket
             to the next line; both allow breaks before U+FE51, U+FF66 and
             U+3031 and after an ASCII space before 。/っ/ー, which is why
             those stay breakable in Breaks.compute. Probed 2026-12-13;
             the per-character results are recorded in
             subagents/fd493-kinsoku/REPORT.md.

Expected   No wrapped line starts with a non-starter and none ends with an
             opening bracket. The 30px pairs (あ。, あっ, 「あ) overflow
             their line whole instead of being split.
