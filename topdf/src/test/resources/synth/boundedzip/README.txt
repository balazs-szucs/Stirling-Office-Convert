Damaged input: odf-odt-missing-central-dir.odt
Damage: The zip central directory is removed; only the local file entries remain.
LibreOffice headless convert: REFUSED (no output). (baseline outcome: REFUSED, recall 0.0; ours before repair: REFUSED)
With this fix the converter recovers the document; recovered.pdf is its output from odf-odt-missing-central-dir.odt.
Text tokens recovered in recovered.pdf: TOKDOCALPHA1, TOKDOCBRAVO2, TOKDOCCHARLIE3, TOKDOCDELTA4, TOKDOCECHO5
Source: exp-offrepair damaged-corpus case odf-odt-missing-central-dir (sha256 in subagents/exp-offrepair/corpus/manifest.jsonl).
