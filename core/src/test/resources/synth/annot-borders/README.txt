Synthetic annotation-border probe (FD528)
==========================================

input.pdf  One-page PDF (640 x 880 pt, PDF 1.7), handwritten objects,
           uncompressed content stream, no compression. 18 annotation
           cells in a 3 x 6 grid; every cell is 140 x 50 pt at
           x = 20/230/440, PDF bottom y = 800/710/620/530/440/350.
           The page content paints a 0.92 grey fill and a 0.5 pt black
           hairline per cell plus the short cell label, so an annotation
           border (or its absence) is visible against both.
output.svg PdfToSvg.writePage output for input.pdf page 1 with the
           FD528 PageSvg changes (see below), generated with the
           patched SOC code. The AnnotBordersSvgTest compares a fresh
           conversion against this file byte for byte and also asserts
           the individual stroke geometry listed here.

Layout (PDF coordinates; cell = x, y, 140 x 50):

  SQ solid           Square, /Border [0 0 2], /C red, /IC light blue.
                     Control: solid 2 pt border, no dash.
  SQ BSdash          Square, /BS << /W 3 /S /D /D [10 5] >>.
                     Dashed 3 pt border, dash 10 on / 5 off.
  SQ bevel+D         Square, /BS << /W 4 /S /B /D [8 4] >>.
                     Border style is beveled, but a dash array is
                     present: MuPDF dashes it anyway.
  SQ solid+Bdash     Square, /BS << /W 3 /S /S >> plus
                     /Border [0 0 3 [8 4]] (no /D in /BS).
                     The legacy /Border dash array is the effective
                     dash: MuPDF dashes it.
  SQ BorderDash      Square, /Border [0 0 3 [8 4]], no /BS.
                     Control for the legacy dash array by itself.
  SQ dash[0]         Square, /BS << /W 3 /S /D /D [0] >>.
                     An all-zero dash paints nothing in PDF.
  FT BSdash          FreeText, /C red, /BS << /W 2 /S /D /D [8 4] >>,
                     /DA (0 0 1 rg /Helv 12 Tf), /Contents (Hello FT).
                     No appearance stream: the border is drawn in the
                     /DA text colour (blue), the box filled with /C.
  LN BSdash          Line, /L diagonal, /BS W3 dashed [8 4], red.
  PG BSdash          Polygon, 4 vertices, /BS W3 dashed [8 4], green
                     border, light-blue interior.
  PL BSdash          PolyLine, 3 vertices, /BS W3 dashed [8 4], blue.
  SQ BEshadow        Square, /Border [0 0 3], /BE << /S /S /D 1 >>.
                     Border effect style /S (shadow).
  SQ BEcloudy        Square, /Border [0 0 3], /BE << /S /C /I 1 >>.
                     Border effect style /C (cloudy). Control.
  LK H/I             Link, /Border [0 0 3], /C blue, /H /I (invert).
  LK H/P             Link, same border, /H /P (push).
  LK H/O             Link, same border, /H /O (outline).
  LK H/N dash        Link, /BS W3 dashed [8 4], blue, /H /N (none).
  LK BEshadow        Link, /Border [0 0 2], red, /BE shadow as above.
  LK H/T             Link, /Border [0 0 3], blue, /H /T.
                     /T is not a defined highlight mode; probed to
                     confirm it is ignored like the others.

All annotations have no /AP appearance stream except none; the
generated appearances are entirely the renderer's business.

What MuPDF does with it (probe, 2026-12-13, mutool draw -r 72,
MuPDF 1.28.x; top-edge pixel counts are from that render):

  * Square/Circle: stroke width from /BS /W else /Border[2] (else 1);
    dash from /BS /D if it is an array, else /Border[3] - applied
    whatever /BS /S says. /S /B, /I and /U draw as a plain solid
    rectangle (no bevel/inset/underline shading) when no dash array
    is present. BE /S /C draws the cloudy border; BE /S /S (shadow)
    draws exactly the plain border - no shadow path at all
    (MuPDF's border-effect reader only recognises cloudy).
    An all-zero dash [0] leaves the top edge empty (0 red px).
  * FreeText/Line/Polygon/PolyLine: generated and drawn, border dash
    included exactly as for Square (FreeText border in the /DA
    colour, box filled with /C).
  * Link: never drawn as an annotation in a static render - no
    border, dash, shadow or highlight-mode effect for any of
    /Border, /BS, /BE, /C, /QuadPoints or /H /N /I /P /O /T.
    (/H only describes the pressed state in an interactive viewer;
    MuPDF also excludes Link from its annotation run list.)

SOC before FD528 (PdfToSvg/PageSvg delegating to PDFBox
constructAppearances) differed on: SQ bevel+D (solid - PDFBox only
dashes when /S is /D), SQ solid+Bdash (solid - PDFBox only reads
/Border[3] when there is no /BS), SQ dash[0] (solid - PageSvg
dropped zero-total dash arrays), and FT/LN/PG/PL BSdash (missing
entirely - those subtypes were not in PageSvg's generated set).

SOC after FD528 (this output.svg): PageSvg now also generates
FreeText, Line, Polygon and PolyLine appearances; points /BS at the
effective dash (MuPDF's rule above) for the generation call and
restores the original /BS entries afterwards, so the document is
not rewritten; and emits an all-zero dash as stroke-dasharray
"0 1" (nothing painted) instead of dropping it. BE shadow and the
link highlight modes render exactly as MuPDF renders them: plain
border for the square, no border at all for links (only the
invisible <a> hit-rectangle in the SVG).

Pixel check (2026-12-13): MuPDF render at 72 dpi vs output.svg
rasterised with rsvg-convert at 72 dpi, red/blue pixel counts along
each cell's top edge (140 px row):

  cell                 MuPDF (red,blue)   SOC (red,blue)
  SQ solid             (140, 0)           (140, 0)
  SQ BSdash            (86, 0)            (86, 0)
  SQ bevel+D           (96, 0)            (96, 0)
  SQ solid+Bdash       (82, 0)            (82, 0)
  SQ BorderDash        (82, 0)            (82, 0)
  SQ dash[0]           (0, 0)             (2, 0)
  FT BSdash            (47, 93)           (47, 93)
  LN BSdash            (4, 0)             (4, 0)
  PG BSdash            (0, 0)             (0, 0)
  PL BSdash            (0, 6)             (0, 6)
  SQ BEshadow          (140, 0)           (140, 0)
  SQ BEcloudy          (0, 0)             (0, 0)
  LK H/I, H/P, H/O,
     H/N dash, BEshadow,
     H/T                 (0, 0)            (0, 0) each

The dash[0] cell differs by 2 corner pixels in the rsvg raster
(join pixels where the zero-length dashes still meet the miter);
MuPDF paints 0. See subagents/fd528-annotborders/REPORT.md.
