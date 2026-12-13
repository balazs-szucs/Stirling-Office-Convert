altchunk -- synthetic DOCX with an HTML w:altChunk (FD460)

input.docx
  Body, in order:
    1. paragraph "beforepara"
    2. <w:altChunk r:id="rIdChunk"/> pointing at word/afchunk.htm
       (relationship type .../aFChunk, content type text/html)
    3. paragraph "afterpara"
  The chunk part is well-formed XHTML:
    <h1>ChunkHeading</h1>
    <p class="note">Chunk <strong>boldword</strong> and
       <em>italicword</em> tail.</p>   (styled by a <style> rule in the chunk)
    <table border="1"> with header North/South and row cellone/celltwo

output.pdf
  The conversion of input.docx by :topdf after FD460. The chunk is shown
  in place, between beforepara and afterpara: heading, paragraph with
  bold/italic runs, and the table as a table.

Behaviour being pinned (DocxAltChunkTest):
  - HTML and XHTML altChunk parts render in place (body, table cells,
    headers, footers and notes all reach the same block reader).
  - No script is run and nothing is fetched. A picture with a relative
    src is resolved against the chunk part inside the package
    (word/afchunk.htm naming media/chunk.png reads /word/media/chunk.png)
    and drawn at its width/height (or natural size); a picture that is
    external (http:, file:, UNC), data:, missing, or has no usable size
    shows its alt text instead. Linked style sheets are not loaded;
    <style> rules and style attributes inside the chunk are applied
    (simple selectors, no positioning, floats or media queries).
  - RTF, MHT and embedded-document chunks, and chunks whose relationship
    or part is missing or external, are left out with the warning
    "An embedded document (altChunk) was not shown: ..." and the result
    is marked partial. That warning text and the before/after flow are
    asserted by DocxAltChunkTest; the geometry (heading below
    beforepara, chunk below the heading, afterpara below the chunk,
    table columns left-to-right) is asserted there too.
