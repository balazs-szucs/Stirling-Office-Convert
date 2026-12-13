input.pdf: one untagged page with five 120x60pt images painted at
(72,620), (72,500), (72,380), (72,260) and (72,140). Top to bottom:
  A image XObject whose stream dictionary carries /Alt "XObject alt FD507X";
  B image painted under marked content /Figure << /Alt "Marked inline alt
    FD507M" >> BDC ... EMC;
  C plain image with a /Text annotation whose /Rect is the image rect and
    whose /Contents is "Annotation contents FD507A";
  D plain control image with no alt text anywhere;
  E image painted under /Span /P1 BDC where the page /Properties entry P1
    carries /Alt "Marked named alt FD507N".
B-E share one plain image XObject, so each per-occurrence text reaches only
its own picture. There is deliberately no structure tree: these are the
sources left when tagged-Figure /Alt (FD07) is absent.

output.docx: the same document converted PDF -> DOCX with the fix in
fix/fd507-alt-harvest2. The five pictures' wp:docPr descr attributes, in
document order, are the XObject /Alt, the marked-content /Alt, the
annotation /Contents, "", and the named marked-content /Alt.

Before the fix every descr was empty: the converter only took picture text
from glyphs painted inside a figure box, so authored /Alt and annotation
text on untagged images never reached the DOCX.

Precedence when several sources describe one picture: glyphs inside the
figure box, then marked-content /Alt, then annotation /Contents, then the
image XObject /Alt. An annotation whose rect is more than 9x the picture
area (a page-wide note) is not treated as describing the picture. Inline
images (BI...EI) and /Alt on form XObjects are not harvested; the marked
scan records image XObjects painted with Do (forms are entered, so images
inside a marked form still count).

The regression tests in AltHarvest2Test build equivalent documents in code
and assert the DOCX descriptions, including the two precedence cases.
synthTrioMatchesDescriptions reconverts this input.pdf and compares descr
attributes with output.docx. To regenerate the trio: FD441_REGEN=1
./gradlew :core:test --tests "*AltHarvest2Test.regenerateSynthFixture"
To reconvert by hand: OfficeConvert.convert(input.pdf, out.docx).
