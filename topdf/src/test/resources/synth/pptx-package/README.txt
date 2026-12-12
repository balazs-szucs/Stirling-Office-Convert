Damaged input: pkg-pptx-main-rels-malformed.pptx
Damage: ppt/_rels/presentation.xml.rels is truncated to 40 bytes mid-element.
LibreOffice headless convert: Produced an empty PDF (no slides). (baseline outcome: EMPTY, recall 0.0; ours before repair: REFUSED)
With this fix the converter recovers the document; recovered.pdf is its output from pkg-pptx-main-rels-malformed.pptx.
Text tokens recovered in recovered.pdf: TOKPPTALPHA1, TOKPPTBRAVO2, TOKPPTCHARLIE3, TOKPPTDELTA4
Source: exp-offrepair damaged-corpus case pkg-pptx-main-rels-malformed (sha256 in subagents/exp-offrepair/corpus/manifest.jsonl).
