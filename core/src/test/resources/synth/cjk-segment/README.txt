CJK word segmentation synth (FD530)

input.pdf: one page, 12pt Arial Unicode MS (subset embedded, 52 KB), 13 lines in 42pt steps.
Each line is drawn with no space glyphs except lines 4-5 (Korean/Latin controls, which carry
real spaces) and line 6 (none). Gap-only lines position the next chunk 3pt (lines 7-9, 11-13)
or 6pt (line 10) past the previous chunk's advance, like a producer that draws each run at an
absolute x instead of emitting a space.

Lines:
 1 zh tight                 glued. MuPDF stext: glued.
 2 ja tight (kanji/kana)    glued. MuPDF: glued.
 3 mixed tight              glued (版本2026...PDF和EPUB。). MuPDF: glued.
 4 ko spaced (real spaces)  words split at spaces. MuPDF: same.
 5 latin control            unchanged. MuPDF: same.
 6 mixed tight              glued (hello世界world...). MuPDF: glued.
 7 ja chunks, 3pt gaps      glued (東京は日本の首都ですコンピュータ); pre-fix SOC split at every
                            chunk gap. MuPDF: glued.
 8 zh, 3pt between glyphs   glued (中文文本示例, 6 glyphs); pre-fix SOC split per character.
                            MuPDF: glued.
 9 hello +3pt+ 世界世界      split before the Han run; pre-fix SOC glued. MuPDF: split.
10 世界世界 +6pt+ hello      split after the Han run at a large gap (script-run boundary);
                            MuPDF never splits after CJK on a gap alone - deliberate divergence.
11 世界世界 +3pt+ hello      glued (small gap after Han is not a word space). MuPDF: glued.
12 2026 +3pt+ 年東京...      split before Han; pre-fix SOC glued. MuPDF: split.
13 zh, uniform 3pt gaps     glued (justified/tracked row). MuPDF: glued.

output.txt is the expected SOC plain-text extraction (PdfToText), one PDF line per text line.
CjkSegmentationTest also asserts every line survives into the DOCX and EPUB bodies.
Regeneration: PyMuPDF script recorded in the FD530 report (subset Arial Unicode MS with
fontTools, chunks drawn at computed x offsets). MuPDF comparison: `mutool draw -F txt` and
PyMuPDF get_text("words") on the same file.
