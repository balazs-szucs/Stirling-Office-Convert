Damaged input: zip-docx-dup-content-real-first.docx
Damage: word/document.xml is stored twice in the zip directory (the second copy has different text).
LibreOffice headless convert: REFUSED (no output). (baseline outcome: REFUSED, recall 0.0; ours before repair: REFUSED)
With this fix the converter recovers the document; recovered.pdf is its output from zip-docx-dup-content-real-first.docx.
Text tokens recovered in recovered.pdf: TOKDOCBRAVO2, TOKDOCCHARLIE3, TOKDOCDELTA4, TOKDOCECHO5, TOKDUPSECOND9
Source: exp-offrepair damaged-corpus case zip-docx-dup-content-real-first (sha256 in subagents/exp-offrepair/corpus/manifest.jsonl).
