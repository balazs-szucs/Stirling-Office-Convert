FD339 KF8 writer trio
=====================

input.epub   Synthetic EPUB (generated with PIL): PNG cover (600x800,
             images/cover.png, properties="cover-image", not referenced by any
             chapter - the shape EpubWriter emits), HD JPEG photo
             (1600x1200, images/hd.jpg, referenced from chapter two), deep
             NCX/nav TOC (Chapter One > Section One > Deep Section), chapters
             longer than one 8192-byte KF8 fragment, internal fragment links.
output.azw3  Kf8Writer conversion of input.epub (checked in).
             EXTH 201 cover offset -> the PNG cover record (600x800);
             EXTH 202 thumbnail offset -> a generated JPEG thumbnail record
             fitting 180x240 and 16 KiB; EXTH 129 -> kindle:embed:<base32 of
             the thumbnail offset>; EXTH 125 -> 3 (HD photo, cover, thumbnail).
             The HD JPEG record is byte-identical to the EPUB entry.

Regenerate output.azw3 by running Kf8Writer on input.epub; records must match
byte-for-byte (the PDB header timestamps are outside the records).
Calibre 9.16 (ebook-convert, isolated config) converted the same input.epub
to an AZW3 with the same cover/thumbnail EXTH records (thumbnail immediately
after the cover in Calibre's manifest order).
