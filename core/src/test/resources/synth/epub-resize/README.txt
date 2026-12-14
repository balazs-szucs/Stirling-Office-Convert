FD267 PDF -> EPUB huge-image downscale (synth trio)

input.pdf   One LETTER page: heading/body text, a 3600x2700 JPEG scan
            drawn at 360x270 pt, and a 120x80 PNG drawn at 180x120 pt.
output.epub OfficeConvert.convert(input.pdf) with the fix applied
            (SOURCE_DATE_EPOCH property pinned for reproducibility).

Before the fix the EPUB embedded the scan at full 3600x2700 resolution.
After: displayed at 360 pt = 480 px at 96 dpi, the 2x display cap is
960x720 px at an effective 192 dpi, so only the scan shrinks to
960x720; the small picture is unchanged. Rendered at display size
(480x360) the shrunk scan matches the embedded original closely
(see EpubResizeTest). DOCX and other office lanes keep full size:
this is the EPUB lane only.
