Truncated EPUB: the zip central directory and end record are gone.

input.epub is a two-chapter EPUB (mimetype, META-INF/container.xml,
OEBPS/content.opf, OEBPS/chap1.xhtml, OEBPS/chap2.xhtml) cut exactly where
its central directory began, so every local entry is complete but no zip
reader that needs the directory (java.util.zip.ZipFile) can open it:
before the fix, conversion failed with "zip END header not found".

output.pdf is the conversion of input.epub by this project: both chapters
read back in spine order (TOKEPUBALPHA1 in chapter one and
TOKEPUBCHARLIE3 in chapter two), recovered by rebuilding the package from
its local headers under the usual entry/size limits. Entries are never
written to disk under their archived names, and names with parent steps
are not readable through the package, so a hostile rebuilt entry cannot
escape the package.

Also probed (not in this fixture): a cut inside the last chapter's data
keeps the text inflated before the cut; a cut that loses a whole spine
chapter is still refused; a file with no readable entry at all is refused
with "no readable entries could be recovered" instead of the raw zip
complaint. LibreOffice headless cannot import EPUB at all, so there is no
oracle output for comparison.
