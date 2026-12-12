Damaged input: rtf-rtf-missing-rtf-header.rtf
Damage: The '{\rtf1' header is replaced by 'garbage '; the body still starts with \ansi control words.
LibreOffice headless convert: Recovered fully. (baseline outcome: FULL, recall 1.0; ours before repair: REFUSED)
With this fix the converter recovers the document; recovered.pdf is its output from rtf-rtf-missing-rtf-header.rtf.
Text tokens recovered in recovered.pdf: TOKRTFALPHA1, TOKRTFBRAVO2, TOKRTFECHO5
Source: exp-offrepair damaged-corpus case rtf-rtf-missing-rtf-header (sha256 in subagents/exp-offrepair/corpus/manifest.jsonl).
