Damaged input: xml-pptx-xml-garbage-suffix.pptx
Damage: Junk '<junk-unclosed' appended after the root element of ppt/slides/slide1.xml.
LibreOffice headless convert: Recovered fully (all slide text). Ours previously dropped slide 1 and kept only slide 2. (baseline outcome: FULL, recall 1.0; ours before repair: PARTIAL)
With this fix the converter recovers the document; recovered.pdf is its output from xml-pptx-xml-garbage-suffix.pptx.
Text tokens recovered in recovered.pdf: TOKPPTALPHA1, TOKPPTBRAVO2, TOKPPTCHARLIE3, TOKPPTDELTA4
Source: exp-offrepair damaged-corpus case xml-pptx-xml-garbage-suffix (sha256 in subagents/exp-offrepair/corpus/manifest.jsonl).
