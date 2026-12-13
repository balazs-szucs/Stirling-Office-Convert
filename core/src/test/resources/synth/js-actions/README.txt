FD452 JavaScript actions: named warning when JavaScript is dropped, never run.

input.pdf is a hand-written one-page PDF (see subagents/fd452-jsactions/gen_synth.py
in the working tree that produced this fixture) carrying JavaScript in every
place the PDF spec allows it, each payload an inert app.alert('FD452_...'):

  - document JavaScript name tree (/Names /JavaScript, named "init")
  - catalog /OpenAction and catalog /AA /O trigger
  - page /AA /O trigger
  - a Link annotation /A JavaScript action
  - a Link annotation /A JavaScript chained (/Next) to a URI action
  - a Text annotation /AA /Fo trigger

plus one plain URI Link annotation as a control, which must keep working.
The visible page text is the two lines in output.txt.

output.txt is the expected text conversion: exactly the visible text, no
JavaScript payload text. Converting the fixture to TXT/DOCX/HTML/EPUB/etc.
must report the conversion partial with a warning naming JavaScript in each
place it was found (document JavaScript, page triggers, link/annotation
actions) and saying it was not run. Nothing may execute the payloads: no
output contains app.alert text, and a JavaScript action chained to a URI
does not turn into that URI (the plain URI control link does survive in
HTML/SVG). The PDF-to-PDF rewrites that keep the actions (optimize, line-art)
say JavaScript was kept; PDF/A-4 also keeps the actions it allows (without a
JavaScript warning, as PdfA4FeaturesTest pins) while still removing and
naming the document/page triggers. PDF/A-1/2 removal warnings name JavaScript
where the removed triggers/actions held it.
