Damaged input: zip-docx-junk-prefix-raw.docx
Damage: 256 junk bytes prepended to the archive; local-header offsets in the central directory are stale.
LibreOffice headless convert: Produced an empty/garbled PDF (no readable text). (baseline outcome: EMPTY+GARBAGECHARS, recall 0.0; ours before repair: REFUSED)
With this fix the converter recovers the document; recovered.pdf is its output from zip-docx-junk-prefix-raw.docx.
Text tokens recovered in recovered.pdf: TOKDOCALPHA1, TOKDOCBRAVO2, TOKDOCCHARLIE3, TOKDOCDELTA4, TOKDOCECHO5
Source: exp-offrepair damaged-corpus case zip-docx-junk-prefix-raw (sha256 in subagents/exp-offrepair/corpus/manifest.jsonl).
