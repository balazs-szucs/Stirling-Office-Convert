EPUB table captions (FD355)

input.epub    One chapter, two tables. The first carries a default
              (top) <caption> "Table One Caption"; the second carries
              <caption style="caption-side:bottom"> "Caption Below
              Table".
output.pdf    Produced by this converter from input.epub. The top
              caption stands above its table's header row; the bottom
              caption stands below its table's last row. Neither is
              dropped, and a display:none caption (covered by the unit
              test, not this book) stays hidden.

Before the fix the caption was never read at all: HtmlTables built the
grid from rows only, so both captions vanished from the PDF (and from
any text extracted from it). Calibre's epub->txt keeps the caption text
(glued to the header row); SOC now keeps it as its own line above or
below the table.
