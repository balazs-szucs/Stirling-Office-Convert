input.xlsx holds text with characters outside the Basic Multilingual
Plane; input.pdf is that sheet (bordered table) rendered by
LibreOffice. output.ods is this converter's PDF-to-ODS result.

Expect in output.ods (content.xml) the full strings, astral
characters included:
  emoji <U+1F600> end
  math <U+1D400> end
  plain text
Before the fix the ODS writer escaped text one UTF-16 char at a time
and dropped every surrogate half, so both astral characters vanished;
the XLSX writer never had the bug. The writer-level test also covers
an astral CJK character; rare-script glyphs can still be missing from
the PDF font's text layer before conversion starts, which is a
different fault.
