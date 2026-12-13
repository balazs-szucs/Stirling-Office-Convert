Synth HTML -> EPUB fixture for the CLI route (FD444).

Files:
  input.html  Self-contained HTML page: a <title> and author meta, two
              top-level headings, body text in each chapter and one inline
              (data:) PNG picture. Nothing is fetched and no other file is
              needed, so the run is identical with or without
              --allow-local-files / --allow-network.
  output.epub The EPUB produced from input.html by this CLI route:
              HtmlDocument laid out straight into the EPUB sink, with no
              PDF in between. Regenerate it with (from the repository root;
              :cli:run starts in the cli project folder, hence $PWD paths):
                ./gradlew :cli:run --args="$PWD/cli/src/test/resources/synth/html-epub-cli/input.html -o $PWD/cli/src/test/resources/synth/html-epub-cli/output.epub --overwrite"
              (run from the repository root; :cli:run uses the assembled
              CLI classpath)
  README.txt  This file.

What output.epub must contain (MainTest checks this structurally, not
byte for byte -- the OPF dcterms:modified stamp changes each run):
  mimetype                 application/epub+zip
  OEBPS/content.opf        dc:title "Synth HTML Book", dc:creator "Synth Author"
  OEBPS/nav.xhtml          Contents entries "First Chapter" and "Second Chapter"
  OEBPS/text/ch1.xhtml     First Chapter heading and its opening words
  OEBPS/text/ch2.xhtml     Second Chapter heading and its closing words
  OEBPS/images/p1.png      the inline picture (manifest items img1)

Other Office inputs are unchanged: a .docx (or .md, .xhtml, ...) asked for
as .epub is still refused, and a folder asked for --format epub takes only
its PDFs and its .html/.htm pages.
