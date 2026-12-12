Metadata survival fixture (branch fix/exp-struct-metadata).

input.pdf   PDF whose info dictionary carries Title "Struct Torture Title",
            Author "Ada Author", Subject "Subject XYZ Unique",
            Keywords "alpha beta gamma" and custom entry
            CustomKeyXYZ = CustomVal123.
output.docx / output.odt
            The same file converted with the fixed converter. Open either file:
            the properties survive (File > Info in Word/LibreOffice shows them).
            Unzip output.docx to see docProps/core.xml (dc:subject,
            cp:keywords, dcterms dates from the source) and
            docProps/custom.xml (CustomKeyXYZ); unzip output.odt to see
            meta.xml (dc:subject, meta:keyword, meta:user-defined).

Survival table (PDF -> X), before the fix only Title and Author crossed:

  property   DOCX                 ODT                    EPUB   HTML   RTF   PPTX/XLSX
  Title      dc:title             dc:title               dc:title title  <title> cp title
  Author     dc:creator           dc:creator             dc:creator -     \author cp creator
  Subject    dc:subject           dc:subject             dc:subject meta  \subject dc:subject
  Keywords   cp:keywords          meta:keyword(s)        dc:subject(s) meta \keywords cp:keywords
  Dates      dcterms:created/     meta:creation-date/    (EPUB keeps  -     \creatim cp dates
             modified (source)    dc:date (source)       modified=now)
  Custom     docProps/custom.xml  meta:user-defined      -        -     -     -

The in-code check is MetadataSurvivalTest (core module), which builds this
kind of info dictionary in memory and unzips every output format.
