Synthetic probe: an HTML lang subtree picks the CJK font variant for shared Han glyphs.

input.html holds one line per case. The Han text is deliberately script-neutral
(中文人山川田 is written identically in simplified Chinese, traditional Chinese,
Japanese kanji and Korean hanja), so only the lang attribute can decide which
regional font draws it:

  line      lang        CJK glyphs drawn by
  nolang    (none)      SC  (the neutral census default, zh-CN)
  hans      zh-Hans     SC
  hant      zh-Hant     TC
  ja        ja          JP
  ko        ko          KR
  trad      zh-Hant     TC  (traditional-only characters 繁體漢字)
  simp      zh-Hans     SC  (simplified-only characters 简体汉字)
  kana      ja          JP  (kana already forced ja before this fix)
  hangul    ko          KR  (Hangul already forced ko before this fix)
  fr        fr          SC  (a non-CJK lang changes nothing)
  nest      ja > span zh-Hant > ja
                        JP JP TC TC JP JP, per glyph

output.txt is the expected extracted text, one line per input line, spaces
removed (the text extractor may separate the Latin label from the Han run).

LangSubtreeTest converts input.html with synthetic regional fonts (Noto Serif
SC/TC/JP/KR and Times New Roman, each covering every probe codepoint, so only
the chosen family can differ) and asserts the embedded font of every CJK glyph
matches the table above, plus the DOCX intermediate's w:lang / w:rFonts
eastAsia names, plus a DOCX whose eastAsia font is the unified "Noto Sans CJK"
with a per-run w:lang. A second HTML document with <html lang="ja"> covers
document-level inheritance. Before the fix every line came out zh-CN: ja, ko
and zh-Hant subtrees all drew with the SC variant.
