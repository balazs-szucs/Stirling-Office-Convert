CJK font line-box metrics (FD689)
=================================

input.docx : synthetic DOCX, 20 pt throughout, space after 0.
             SplitCjk is a Liberation Sans renamed, given CJK glyphs and split
             line metrics (2048 upm): hhea/typo 1536/-512 with no gap is a
             1.0 em line, while the window metrics 1024/256 sum to 0.625 em,
             leaving 0.375 em of external leading. It stands in for Songti SC,
             whose hhea line is 1.4 em inside a 1.0 em window box.
             PlainSans is Liberation Sans renamed, metrics untouched
             (hhea and window both 1854/434, gap 67: a 1.15 em line).
             Each labelled section is a paragraph pair whose baseline pitch
             (second word y minus first word y in output.pdf) is asserted
             by DocxCjkLineBoxTest.theSynthFixtureKeepsEverySectionsPitch.
output.pdf : the same input converted by the fixed :topdf converter with
             only SplitCjk.ttf and PlainSans.ttf as fonts (--no-system-fonts).

Sections and expected pitches (pt at 20 pt):
  SplitCjk single   line=240 auto, SplitCjk   pitch 23.75 (Ann->Bob)
                    = the font's own 1.0 em line (20) plus Word's East Asian
                      extra on the window box (0.3 x 0.625 em = 3.75).
                      Keeping the external leading matters: discarding it
                      gave 16.25, under the font's own line height.
  SplitCjk exact    line=400 exact, SplitCjk  pitch 20.0 (Cat->Dan)
  PlainSans single  line=240 auto, PlainSans  pitch 23.0 (Eve->Fox)

Probing behind this (20 pt, baseline pitch in em):

  font             hhea    win     Chrome  LO-HTML  LO-DOCX  SOC before  SOC after
  Songti SC        1.400   1.000   1.388   1.400    1.778    1.300       1.700
  Hiragino Sans GB 1.500   1.162   1.463   1.500    1.770    1.511       1.849
  Hiragino Sans W4 1.500   1.257   1.463   -        1.770    1.634       1.877
  Arial Unicode MS 1.340   1.340   1.313   1.340    1.700    1.742       1.742
  Heiti SC         1.030   1.000   1.050   1.030    1.300    1.300       1.330
  Apple SD Gothic  1.200   1.200   1.200   1.200    1.523    1.560       1.560
  Arial (control)  1.150   1.117   1.163   -        1.150    1.150       1.150

Chrome and LibreOffice HTML both use the hhea line for line-height:normal;
LibreOffice DOCX single spacing is about 1.27 x (hhea ascent+descent) plus
the hhea gap for these fonts. SOC now uses the font's own line, with no
East Asian extra, for HTML, and keeps the external leading under Word's
extra for DOCX. SOC's HTML path did not resolve Songti/Heiti/Hiragino family
names on this machine and substituted Arial Unicode MS instead; that is a
font-discovery matter, separate from these line metrics.
