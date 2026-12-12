# paged-target-string-recto

Synthetic fixture for FD06 paged-media fixes. Input: `input.html`;
expected output after the fix: `fixed-output.pdf` (2 pages).

- Page 1: TOC row reads `TOCH2......2` — `target-counter(url(#ch2), page)`
  resolves to the target's page (the declaration was previously dropped by
  the CSS url() guard). Header is `H[]`: the CHAPONE setter is mid-page, so
  `string(chap, start)` is the (empty) entry value.
- Page 2: `break-before: recto` starts a new page (previously ignored) and
  the CHAPTWO heading is the first element on the page, so the header reads
  `H[CHAPTWO]` (`string(chap, start)` takes the first assignment).

Behavioural coverage lives in `GeneratedTest` (url/attr-url target-counter,
recto/verso breaks) and `MarginBoxesTest` (string start policies).
