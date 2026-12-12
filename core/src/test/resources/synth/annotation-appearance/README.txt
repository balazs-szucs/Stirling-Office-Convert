Text that lives only in annotations, not in page content. Open a PDF: the heading is page
text; below it the annotation text. Open the .txt: the same words, extracted.

freetext-contents.pdf/.txt - FreeText annotation with /Contents and /DA but no /AP
appearance stream; viewers synthesize the note, and so does the converter.
widget-value.pdf/.txt - text field widget with /V (and /DA) but no /AP appearance;
the value is the text a viewer draws.
widget-with-appearance.pdf/.txt - text field widget whose /AP appearance stream shows
'Shown appearance text'; its /V says something else and is not extracted.
