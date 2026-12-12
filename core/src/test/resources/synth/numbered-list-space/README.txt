Human-verifiable synth fixture for exp-txt-numbered-list-space.
input.pdf (PDFBox-built) prints, top to bottom:
  1. Numbered alpha item
  2. Numbered beta item
  3. Numbered gamma item
  2021. A year in review of events.
Each numbered line is ONE text-showing operation, so the gap after the marker is an ordinary word space.
Intended reading order: alpha, beta, gamma, then the 2021 prose paragraph.
expected.txt / output.txt: converter plain-text output (same order, numbers kept as text).
expected.md / output.md: converter Markdown output; the three items form one ordered list ("1."/"2."/"3." lines)
and the 2021 paragraph stays literal prose. Before the fix Markdown escaped each number ("1\\.") as its own
paragraph and HTML emitted no list, because the numbered-marker test required a gap wider than a word space.
