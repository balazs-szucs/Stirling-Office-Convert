ODP placeholder shapes with content were dropped entirely (presentation:placeholder="true"
frames with text-box content rendered nothing). Empty placeholders still skipped (no
auto-generated "Subtitle" prompt text).

input.odp: title + outline placeholder frames carrying text, one empty subtitle placeholder.
output.pdf: fixed converter. LO.pdf: LibreOffice 26.8 render (oracle).
Before fix: text recall 0/3 strings. After: 3/3, sizes/colours LO-equal.
