ODT style interning probe (PDF -> ODT automatic styles)

input.pdf is a two-page PDFBox synth (LETTER, standard Type1 fonts):

  page 1: bold heading; 8 body lines, each plain/bold/plain/italic/plain
          runs on one baseline; 3 Times 12pt red lines; 2 Courier lines;
          a 3x3 ruled grid (cells "Head one" .. "West value")
  page 2: same heading and body lines again; two identical bullet runs of
          3 items separated by an interlude paragraph; the same ruled grid

output.odt is input.pdf converted with PdfToOdt.convert(PdfToDocx.Options.defaults())
by the fixed code. In its content.xml the repeated shapes intern to one
automatic style each, named in first-seen order:

  text styles   T1 bold, T2 italic, T3 Times New Roman 12pt #c00000,
                T4 Courier New 10pt -- 29 <text:span> references in all,
                so bold/italic spans from both pages share T1/T2
  table style   one Tbl1 shared by both grids, one Cell1, one column style
                (all three columns are 132pt wide), two row styles
  lists         the two bullet runs are text:list elements; their
                paragraphs share paragraph styles with page-1 body lines
                of the same layout

The point of the fixture is that serialising a span/paragraph/cell style
once per signature (instead of rebuilding its properties string at every
occurrence) changes nothing: OdtStyleInternTest locks this by converting
input.pdf and comparing content.xml and styles.xml byte for byte with
output.odt (meta.xml is excluded; it carries creation timestamps).
Regenerate the trio by converting input.pdf to ODT with default options.
