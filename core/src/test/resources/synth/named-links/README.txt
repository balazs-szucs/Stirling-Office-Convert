Named-destination link fixture (branch fix/exp-struct-named-links).

input.pdf   Three-page PDF with three kinds of link on page 1-2:
            a URI link (https://example.com/spec-alpha?x=1), a GoTo link to
            the named destination "named-chapter-alpha" (-> page 2), and an
            explicit GoTo link to page 3.
output.docx The same file converted to DOCX by the fixed converter.

Open output.docx in Word/LibreOffice: NAMEDLINKTEXT is a hyperlink to an
internal bookmark; the URI link opens the spec URL; the explicit link jumps
to page 3. Unzip output.docx to see the mechanism in word/document.xml:
the named link is w:anchor="d_named_chapter_alpha" (Word bookmark names
allow only letters/digits/underscores, so the PDF name is mangled under a
d_ prefix), and page 2's first paragraph carries
<w:bookmarkStart w:name="d_named_chapter_alpha"/>. Before the fix both
internal links degraded to page bookmarks (_Pg2, _Pg3) and the destination's
name was lost. ODT and HTML outputs carry the same bookmark name
(text:bookmark / <a id="d_named_chapter_alpha">).

Survival table (PDF link -> DOCX):

  URI action                    hyperlink rel (external)      unchanged
  GoTo named destination        w:anchor=<mangled name>       name kept
  GoTo explicit page            w:anchor=_Pg<page>            unchanged
  named dest itself             bookmark on target page       placed

The in-code check is NamedDestinationLinksTest (core module).
