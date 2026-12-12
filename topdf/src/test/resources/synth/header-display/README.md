# header-display - present headers/footers print even with display=false

`input.odt`: hand-built ODT, master page with
`<style:header style:display="false">MAINHIDDEN</style:header>` and
`<style:header-first>FIRSTONLY</style:header-first>`; two pages.

- `lo.pdf`: LibreOffice 26.8 - page 1 `FIRSTONLY`, page 2 `MAINHIDDEN`:
  LO ignores `style:display="false"` on headers.
- `output.pdf`: this converter - text now identical to LO on both pages.

Before the fix page 2 had no header (pixdiff p1 0.14%, p2 0.16% - small
because headers are small text, but the text recall failed). After:
pixdiff p1 0.09%, p2 0.11%, header text exact. A companion probe with
`header-first style:display="false"` behaves the same in LO and now here.

Fix: `WordPages.shown` is presence-based. Test:
`OdtTest.aHeaderMarkedNotDisplayedStillPrints`.
