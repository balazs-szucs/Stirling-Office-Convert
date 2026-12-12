# image-alt — human fixture trio

`make_fixture.py` (stdlib only) builds the two inputs; this README is the third piece.

- `alt-carriers.pdf` — one picture per PDF alt carrier:
  1. marked-content property list `/Figure <</Alt (Bar chart of quarterly growth)>> BDC`
     (WCAG technique PDF1, example 4);
  2. `/Span <</ActualText (Wordmark set as a picture)>> BDC` around the image;
  3. structure-tree form: `/Figure <</MCID 0>> BDC` plus a Figure structure
     element with `/Alt (Diagram of the water cycle)` — the form Adobe
     Acrobat's Tags panel writes.
- `alt-book.epub` — one chapter with `<img alt="Bar chart of quarterly growth">`.

Expected after the ef08 fix:

- PDF -> EPUB: all three alt strings reach an `<img alt="...">` in the EPUB
  chapters (harvested into `Picture.description`, which the EPUB/DOCX/Markdown
  writers emit); a picture with no carrier keeps `alt=""`.
- EPUB -> PDF: the alt reaches the PDF as the `/Alt` entry of a `/Figure`
  marked-content property list wrapping the image (PDF has no img attribute;
  SOC output is untagged, so the property-list carrier WCAG PDF1 documents is
  the one written — there is no StructTreeRoot to hang a Figure element on).
- EPUB -> PDF -> EPUB round trip preserves the alt.

Not harvested, by design: annotation `/Contents`. That entry describes the
annotation itself (PDF/UA Annot structure), and no spec links an annotation
to a neighbouring image; a rectangle-overlap guess would attach the wrong
text to the wrong picture.

Verify (headless):

```sh
python3 make_fixture.py
JAVA_TOOL_OPTIONS=-Djava.awt.headless=true ./gradlew --no-daemon --offline :core:test \
  --tests "stirling.software.officeconvert.PdfImageAltTest"
JAVA_TOOL_OPTIONS=-Djava.awt.headless=true ./gradlew --no-daemon --offline :topdf:test \
  --tests "stirling.software.officeconvert.topdf.EpubImageAltTest" \
  --tests "stirling.software.officeconvert.topdf.docx.DrawingAltTest"
```

The Java tests synthesize the same carriers with PDFBox/Jsoup builders; this
directory is the same fixture in a form a human can open in Acrobat, Calibre
or a reader app.
