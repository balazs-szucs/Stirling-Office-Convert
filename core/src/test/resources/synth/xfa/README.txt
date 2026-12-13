FD451 synth trio: dynamic XFA form (template + datasets packets)

input.pdf  Hand-built minimal PDF (1 page, uncompressed streams, written
           directly with a computed xref; no generator library). Page text
           "XFA Order Form" / "Applicant:" / "City:" in Helvetica, plus two
           AcroForm text widgets:
             - applicantName (form1.applicantName): /V (StaticPlaceholder)
               and a widget appearance stream drawing "StaticPlaceholder".
             - city (form1.city): no value, no appearance stream (blank).
           /AcroForm carries /XFA as the packet array
           [(template) 5 0 R (datasets) 6 0 R] and /NeedAppearances true.
           The template packet is a minimal XFA template naming fields
           applicantName and city in subform form1 and description in the
           nested subform form1.items. The datasets packet binds
           DynamicAdaLovelace / DynamicParis / DynamicWidgetDescription.
           Those dynamic values exist only in the datasets packet.

output.txt  PDF-to-text conversion of input.pdf (OfficeConvert / PdfToText).
           It contains the static heading and the applicant widget's static
           appearance ("StaticPlaceholder"), an empty City line for the
           appearance-less widget, and none of the Dynamic* dataset values.
           pdftotext shows the same static-only rendering.

Expected conversion behaviour (XfaFormTest):
  - result.partial() is true and warnings() contains one named warning:
    "Dynamic XFA form content is not rendered; static appearance kept
    (fields: form1.applicantName, form1.city, form1.items.description);
    full XFA rendering is not supported"
  - DOCX output keeps "StaticPlaceholder" and none of the Dynamic* values.
  - Full XFA rendering is out of scope: no XFA template/datasets evaluation
    is attempted anywhere in the converter; the warning above is the
    honest surface, so a blank widget is never passed off silently.
