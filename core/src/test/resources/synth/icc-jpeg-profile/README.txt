A PDF page with one solid JPEG picture.
The JPEG bytes carry no colour profile of their own.
Its colours are defined only by the profile stored in the PDF.
Converting to SVG decodes the picture through that profile first.
The SVG therefore holds a converted PNG picture, not a raw JPEG copy.
