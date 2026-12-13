Synthetic Tr 3 (invisible rendering-mode) OCR text fixture for FD447.

input.pdf (Letter, one page) contains, over a full-page greyscale scan image:
- Tr 0: "VISIBLEPRINTEDHEAD visible line." at the top (the only visible glyphs)
- Tr 3: "OCRINVISIBLEMARK first part of the scanned paragraph continues here."
  and "SECONDOCRPARA end of invisible text." (the invisible OCR layer)
- Tr 7: "CLIPONLYMARK never painted" (invisible-clip text that no later paint
  fills, so it only shaped a clip and must stay out of the text)

The visible glyphs are deliberately a substantial fraction of the page text
(29 printing glyphs against ~85 invisible ones), so this is the mixed case
that used to drop the whole OCR layer: the old OcrText rule only promoted
hidden text when it outnumbered visible text more than four to one, or when
there was no visible text at all. output.txt is the expected plain-text
extraction (compared whitespace-normalised by Tr3TextTest).

Generated with PyMuPDF (insert_image of a PIL JPEG scan of ruled lines;
insert_text with render_mode 0, 3 and 7 respectively), the same shapes
OCRmyPDF/ABBYY produce: a scan image with its text layer at Tr 3.

Extraction must yield output.txt (TXT, DOCX and EPUB), must not contain
CLIPONLYMARK, and page rendering (SVG, raster) must still not paint the
Tr 3 glyphs: in SVG they appear only as fill-opacity="0" text.
