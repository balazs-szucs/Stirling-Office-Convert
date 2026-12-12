# Named colour space used only by a shading

A shading (`/Sh1`) whose `/ColorSpace` is the resource name `/CS1`, plus an unused
`/CSUnused`. The colour space name never appears in the content stream (`/Sh1 sh` only),
so a usage scan of content operators alone drops `/CS1` and the shading then resolves to
no colour space (renders wrong). The optimizer must treat names referenced from shading
dictionaries, image XObjects (and soft masks), shading patterns, and other colour space
entries as used, while still dropping genuinely unused entries.

| | input.pdf | optimized.pdf |
|---|---|---|
| bytes | 840 | 634 |
| objects (incl. ObjStm/XRef in output) | 5 | 6 |
| `/ColorSpace` keys | CS1, CSUnused | CS1 |
| `/Shading` keys | Sh1 | Sh1 |

`qpdf --check` passes on both. Regression test: `NamedColourSpaceTest` (also covers the
image-XObject and Indexed-base spellings, with render comparison).
