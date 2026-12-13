FD524 richmedia synth trio.

input.pdf: one page (612x792, Helvetica) carrying five visible media
annotations, each with a /Contents label naming its payload:

  1. RichMedia (top left)   -- embedded clip.mp4, poster appearance:
                               a form showing a solid red image
  2. Sound (top right)      -- embedded sound stream, poster
                               appearance: solid green image
  3. Movie (middle left)    -- movie trailer.mov, poster appearance:
                               solid blue image
  4. 3D (middle right)      -- embedded U3D model stream, poster
                               appearance: solid orange image
  5. RichMedia (lower left) -- same clip, NO appearance stream

Posters are 18x8 DeviceRGB image XObjects drawn into 180x80 appearance
forms (with a black border stroke); the embedded media streams are
small placeholder byte strings (FAKE-MP4-DATA, FAKE-AUDIO-DATA,
FAKE-U3D-MODEL) that no output may carry.

output.txt: expected PdfToText output of input.pdf.
RichMediaAnnotationsTest.synthTrioMatchesGoldenText compares against it.

The same test converts input.pdf to DOCX, EPUB and SVG and asserts, for
each format, that (a) a named warning per subtype says its media is not
carried into the output (partial=true), with the no-appearance RichMedia
getting the "no appearance to show" wording, (b) the four poster images
are rendered (DOCX word/media images, EPUB OEBPS/images pictures, SVG
<image> elements), and (c) no placeholder media bytes leak into any
output. A hidden Sound annotation added in memory must not be warned.
