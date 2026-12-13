Synthetic DOCX with bookmarks and internal hyperlinks, and the PDF it converts to.

input.docx is a four-page document. Page 1 holds only links, one per paragraph:
GoToc, GoRange, GoFld, GoBlock, GoCell, GoHidden, GoCase and GoMissing.
Page 2 holds a heading paragraph whose bookmark is the hidden table-of-contents
bookmark _TocTarget, a RangeMark range over three paragraphs, and the target
of a HYPERLINK field that uses the \l switch (FldMark).
Page 3 holds BlockMark as a block-level bookmark start in the body before its
paragraph, and CellBlockMark as a block-level bookmark start inside a table
cell before its paragraph.
Page 4 holds the hidden bookmark _HiddenMark and CaseMark, which the page 1
link reaches only when bookmark names are matched ignoring case. GoMissing
names a bookmark that does not exist, so it must produce no link annotation.

Expected output.pdf: named destinations _TocTarget, RangeMark and FldMark on
page 2, BlockMark and CellBlockMark on page 3, and _HiddenMark and CaseMark
on page 4. The seven links on page 1 point at pages 2, 2, 2, 3, 3, 4 and 4.
DocxBookmarksTest asserts both against a fresh conversion of input.docx and
against the stored output.pdf.
