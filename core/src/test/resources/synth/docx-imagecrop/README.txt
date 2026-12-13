Synth fixture: PDF -> DOCX image crop fidelity (FD287)

input.pdf   7 pages (LETTER). Each page draws the same 400x200 image into a
            200x100 pt box and a caption line below it. Clipping and turning
            are raw PDF content-stream operators (re W n clip, cm matrix).
output.docx PdfToDocx.convert(input.pdf, ..., PdfToDocx.Options.defaults()).

Expected DOCX geometry per page (DocxImageCropTest asserts these):
srcRect percentages are in 100000ths; extents are EMU (12700 per point) and
are the visible (clipped) frame, not the full image box. The embedded media
stay the full 400x200 source images; cropping is expressed by a:srcRect.

Page 1  plain clip (re 140 530 110 50; cm 200 0 0 100 100 500)
        srcRect l=20000 t=20000 r=25000 b=30000, extent 1397000x635000 (110x50 pt)
Page 2  page CropBox (100,100)-(512,692); image at (80,560) 200x100 spills off
        the left crop edge by 20 pt
        srcRect l=10000 t=0 r=0 b=0, extent 2286000x1270000 (180x100 pt)
Page 3  turned 270 (re 220 550 40 100; cm 0 200 -100 0 300 500)
        srcRect l=25000 t=20000 r=25000 b=40000, extent 1270000x508000, rot=16200000
Page 4  turned 90 (re 220 550 40 100; cm 0 -200 100 0 200 700)
        srcRect l=25000 t=40000 r=25000 b=20000, extent 1270000x508000, rot=5400000
Page 5  turned 180 (re 140 530 110 50; cm -200 0 0 -100 300 600)
        srcRect l=25000 t=30000 r=20000 b=20000, extent 1397000x635000, rot=10800000
Page 6  mirrored (re 140 530 110 50; cm -200 0 0 100 300 500)
        srcRect l=25000 t=20000 r=20000 b=30000, extent 1397000x635000, flipH=1
Page 7  turned 180 and mirrored (re 140 530 110 50; cm 200 0 0 -100 100 600)
        srcRect l=20000 t=30000 r=25000 b=20000, extent 1397000x635000, rot=10800000 flipH=1

Display-space clip fractions must be mapped into source space: for a turned
or mirrored picture the display edges a source edge meets are swapped, and
the pre-rotation extent swaps width/height on quarter turns. Before the fix,
pages 3-7 emitted no srcRect and the full 200x100 pt extent.
