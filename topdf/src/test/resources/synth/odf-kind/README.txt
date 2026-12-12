Damaged input: odf-odt-mimetype-wrong-content.odt
Damage: The mimetype entry says text/plain instead of the OpenDocument text media type (the manifest repeats the error; only content.xml declares the right type).
LibreOffice headless convert: REFUSED (no output). (baseline outcome: REFUSED, recall 0.0; ours before repair: REFUSED)
With this fix the converter recovers the document; recovered.pdf is its output from odf-odt-mimetype-wrong-content.odt.
Text tokens recovered in recovered.pdf: TOKDOCALPHA1, TOKDOCBRAVO2, TOKDOCCHARLIE3, TOKDOCDELTA4, TOKDOCECHO5
Source: exp-offrepair damaged-corpus case odf-odt-mimetype-wrong-content (sha256 in subagents/exp-offrepair/corpus/manifest.jsonl).
