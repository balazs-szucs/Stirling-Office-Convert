Synthetic EPUB OpenType case.

input.epub: one chapter ("Hello polish", "office Zebra 12345" and an
uppercase-transformed line) set in @font-face family Synth, backed by
the Latin subset of STIXGeneral.otf in /fonts/stix-latin.otf (OTTO
sfnt, CFF outlines, 200 glyphs, 30980 bytes). The full STIXGeneral.otf
(3302 glyphs, 369156 bytes) was subset to Latin with fontTools
(pyftsubset --unicodes="U+0020-007E,U+00A0-00FF" --layout-features='*'
--name-IDs='*' --notdef-glyph --recommended-glyphs) to keep the
fixture small; it still carries glyphs the chapter never shows.

output.pdf: OfficeToPdf.convert(input.epub) with the fix in place.
The draws use embedded STIXGeneral programs subset to the shown
glyphs (CIDFontType0C), smaller than the fixture font, and text
extraction keeps "Hello polish" and the transformed uppercase line.

EpubToPdfTest.theSynthEpubOpenTypeTrioInputDrawsItsFontSubset covers
this pair. Regenerate input.epub by zipping the chapter, style.css
(@font-face Synth -> fonts/StixLatin.otf), toc.ncx, content.opf and
META-INF/container.xml around the fixture font, then convert it.
