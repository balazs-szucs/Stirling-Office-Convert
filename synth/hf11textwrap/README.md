# hf11textwrap — text-wrap: balance/pretty fixture

`input.html` carries four 200pt blocks on A4 with 72pt margins (content x=72..272),
14pt text: plain, `text-wrap:balance`, plain (orphan), `text-wrap:pretty`.
`expected.txt` is the line geometry each block must produce;
`output.txt` is the geometry measured from the current build (word x/width).

Regenerate: run `Hf11TextWrapTest` (topdf) — it asserts the same properties
per block (balanced range well under greedy, pretty last line carries two
words) with the measured geometry in the failure messages. On the pre-fix
base (386b68f8) the property is ignored, so blocks 2 and 4 come out
byte-identical to blocks 1 and 3 and the balance/pretty tests fail (the
>6-line, single-line, complete-last-line and shorthand-reset guards pass
there by design).

Chrome reference (headless Chrome print, same boxes): greedy lengths
179.9/193.9/165.6/66.5 balanced to 167.1/157.0/139.6/142.2; pretty turns a
lone `remains` last line into `orphan remains` (Chrome's score-based
breaker also pulls a word off the line before that; ours moves only the
words the penultimate line must give up).
