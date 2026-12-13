Outline headings synth trio (FD440)

input.pdf
  Three LETTER pages, all headings set in the body face at body size
  (Times-Roman 12pt, same as the body lines), so font-size heuristics
  alone cannot recognise them. Every page also carries the running
  header "Field Manual" (Helvetica 9pt) at the top.
    page 1: "Alpha Chapter One" (top), body, "Alpha Setup Notes", body
    page 2: "Beta Chapter Two" (top), body, "Beta Daily Use", body
    page 3: "Gamma Chapter Three" (top), body
  PDF outline (bookmarks):
    Alpha Chapter One -> page 1
      Alpha Setup Notes -> page 1
    Beta Chapter Two -> page 2
      Beta Daily Use -> page 2
      Missing Section -> page 3 (no matching line: must be ignored)
    Gamma Chapter Three -> page 3
  Document title: "Outline Headings Probe"

output.epub
  OfficeConvert conversion of input.pdf with outline-seeded headings:
  nav.xhtml / toc.ncx list the three chapters (each starting its own
  chapter file) with the two sections nested under them, the chapter
  headings are <h1> and the sections <h2>, and "Missing Section" does
  not appear. The running header is not a heading.

Regeneration: OutlineHeadingsTest.writeOutlinePdf builds input.pdf;
converting it with OfficeConvert produces output.epub.
