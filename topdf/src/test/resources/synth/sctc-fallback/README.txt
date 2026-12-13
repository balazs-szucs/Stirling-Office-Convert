FD655 synth trio: Simplified<->Traditional fallback in per-codepoint font selection.

input.docx: two paragraphs, each one run with an eastAsia font and language.
  1. eastAsia="Microsoft JhengHei", zh-TW, text "A體國學这"
     (A, three traditional-only characters, one simplified-only character)
  2. eastAsia="Microsoft YaHei", zh-CN, text "A体国学體"
     (A, three simplified-only characters, one traditional-only character)

output.pdf: produced by the fixed converter with a hermetic synthetic font set
(PostScriptFonts faces named Microsoft JhengHei / Microsoft YaHei / Noto Sans SC /
Noto Sans TC). The SC face cmap-covers the traditional-only codepoints and the TC
face covers the simplified-only ones except U+8FD9, so coverage alone would pick
the wrong variant; only the variant preference can be right:

  - traditional-only characters draw from a TC face in both paragraphs
  - simplified-only characters draw from an SC face in both paragraphs
    (U+8FD9 crosses to SC because the TC face lacks it - a box would be worse,
    and the codepoint itself is never converted)
  - extracted text is byte-for-byte the input text (no SC<->TC conversion)

Verified by DocxSctcFallbackTest.theSynthTrioConvertsWithTheSameVariantChoices,
which re-converts input.docx with the same synthetic fonts and checks the
per-character fonts of both the fresh output and this committed output.pdf.
Regenerate by re-running that conversion (DocxSctcFallbackTest.fonts/body).
