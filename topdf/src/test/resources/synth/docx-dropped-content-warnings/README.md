# docx-dropped-content-warnings

Fixture for FD306: content SOC drops must not vanish silently.

`input.docx` body, in order:

1. paragraph `beforealt`
2. `<w:altChunk r:id="rIdAlt"/>` — SOC does not render altChunk content at all
3. a chart drawing whose `r:id` has no relationship in the package
4. paragraph `afteralt`

Expected conversion (`output.pdf`, and `DocxDroppedContentWarningsTest`):

- one page containing `beforealt` and `afteralt`
- warning `An embedded document (altChunk) was not shown`
- warning `A chart could not be read: its relationship could not be found`

Before the fix both were dropped with no warning (empty warning list).
