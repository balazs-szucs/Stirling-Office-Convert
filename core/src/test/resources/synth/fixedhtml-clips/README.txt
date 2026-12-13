Synthetic clipped/masked-image PDF for PDF -> FixedHtml (PdfToHtml.convertFixed).

input.pdf   Two 480x360 pt pages on a pale-yellow (255,242,191) background.
output.html PdfToHtml.convertFixed with FixedHtml.Text.PICTURE at default options,
            captured from the converter. PdfToFixedHtmlClipsTest decodes both this
            file and freshly converted HTML and samples the page pictures.

Each cell is 160x120 pt; 120x120 pt images are painted at cell x+20. Expected
colours below were verified against a MuPDF render at 144 dpi.

Page 1
  A (0,240)  Circle clip path (W n) on a blue image: centre blue, corner yellow.
  B (160,240) Image /SMask (DeviceGray, left white / right black): left magenta,
             right yellow.
  C (320,240) Image colour-key /Mask [255 255 0 0 0 0]: red half keyed out
             (yellow), blue half kept.
  D (0,120)  ExtGState /SMask /Alpha soft-mask form (proper /Group): left orange,
             right yellow.
  E (160,120) ExtGState /ca 0.5 purple image: ~(192,121,223).
  F (320,120) Rect clip inside q...Q for a red image, then a blue image after Q:
             whole cell blue (no clip leak).
  G (0,0)    Form XObject with internal rect clip on a dark image: inside dark,
             outside yellow.
  H (160,0)  Even-odd clip (W*) rect-with-hole on teal: ring teal, hole yellow.
  I (320,0)  Image /SMask with /Decode [1 0] (inverted): left rust, right yellow.

Page 2
  A (0,240)  ExtGState /SMask /Alpha whose form has NO /Group entry: left orange,
             right yellow. (MuPDF masks; PDFBox needs the /Group attributes
             GuardedRenderer now supplies.)
  B (160,240) Same, but the form's /Group has no /S: left orange, right yellow.
  C (320,240) A filled rect (not an image) under the no-/Group mask of A:
             left blue, right yellow.
  D (0,120)  Control: proper /Group soft mask as page 1 D.
  E (160,120) SMask image under a flipped CTM (-120 0 0 120): mask-left half
             lands on the right: left yellow, right magenta.
  F (320,120) Form containing a soft-masked image, invoked here: left orange,
             right yellow.
  G (0,0)    The same form invoked a second time: left orange, right yellow.
  H (160,0)  Luminosity soft mask with /BC [1 0 0] and a half-alpha grey form:
             orange blended to ~(255,200,114).
  I (320,0)  Image /SMask at half size (60x120 stretched over 120x120):
             left magenta, right yellow.

Images are uncompressed-pixel FlateDecode streams assembled as raw PDF objects
(no producer metadata), so the file is byte-stable and regenerable by hand.
