# rtf-pn: bare `\pn` must not swallow the rest of the document

- `input.rtf`: old-style list `{\listtext\pntext…}\pn\pard…`, then a centred
  paragraph and a `\pagebb` paragraph.
- LibreOffice 26.8 expected behaviour: bullet list item renders, centred
  paragraph renders centred, `\pagebb` starts page 2 (2 pages total).
- On `origin/main` the bare `\pn` (a paragraph control, not a destination)
  put the enclosing document group into skip-destination state, dropping
  everything after it: only "Before-MARKER." survived (1 page).
- `fixed-output.pdf`: after removing `pn` from the RTF reader's skipped
  destinations, all markers present, 2 pages.
