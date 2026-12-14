Synthesized marked-content imbalance specimen (FD52 probe 04).

Content stream (markers BEFORE_FD52 / GarbledXX / AFTER_FD52):
  BT (BEFORE_FD52) Tj ET
  /Span <</ActualText (REPLACED_FD52)>> BDC
  BT (GarbledXX) Tj ET
  BT (AFTER_FD52) Tj ET
  (no EMC -- the ActualText span is never closed)
  blue rect fill

Oracle: MuPDF 1.28.5 `mutool draw -F txt` applies the unclosed
/ActualText to everything the span covers:
  BEFORE_FD52 REPLACED_FD52   (GarbledXX replaced; AFTER_FD52 also
                               inside the never-closed span)

SOC fixed build (OfficeConvert TXT, output.txt):
  BEFORE_FD52 REPLACED_FD52

Pre-fix SOC kept GarbledXX and AFTER_FD52 and lost the replacement,
because GlyphCollector only applied /ActualText on EMC.
