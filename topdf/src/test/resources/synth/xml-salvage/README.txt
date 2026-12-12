Damaged input: xml-docx-xml-invalid-chars.docx
Damage: Illegal XML control characters (0x00, 0x01, 0x07, 0x0B, 0x0C, 0x1F) inside the first paragraph text of word/document.xml.
LibreOffice headless convert: REFUSED (no output). (baseline outcome: REFUSED, recall 0.0; ours before repair: REFUSED)
With this fix the converter recovers the document; recovered.pdf is its output from xml-docx-xml-invalid-chars.docx.
Text tokens recovered in recovered.pdf: TOKDOCALPHA1, TOKDOCBRAVO2, TOKDOCCHARLIE3, TOKDOCDELTA4, TOKDOCECHO5
Source: exp-offrepair damaged-corpus case xml-docx-xml-invalid-chars (sha256 in subagents/exp-offrepair/corpus/manifest.jsonl).
