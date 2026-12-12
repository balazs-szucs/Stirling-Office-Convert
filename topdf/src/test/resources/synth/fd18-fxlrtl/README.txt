Input: RTL fixed-layout EPUB with a manifest-only cover-image (not in spine).
Chapters: semicolon-separator viewport page-spread-left (600x800), an
icon-first SVG chapter with no viewport meta, a page-spread-center page, a
page-spread-right page, and a trailing reflowable chapter.
Output: PDF made with this branch CLI from input.epub.
Expect 7 pages: cover 450x600pt, SemicolonLeftPage 450x600, IconTrapPage
450x600 (inherited size, not the 24x24 icon), RtlCenterPage 450x600 with no
blank before it, a blank 450x600 page, RtlRightPage 450x600, then
ReflowAfterFixed back on the default A4 book page.
Run: java -jar cli.jar input.epub -o output.pdf
