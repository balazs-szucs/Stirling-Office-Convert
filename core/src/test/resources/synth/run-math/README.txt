A run style carrying Office Math and its own line height, as PDF display maths produce
through FormulaLines (glyph math) and as the DOCX writer emits as an equation.
input.json and output.json are the same Stirling Office Convert JSON: the "xi" run style
holds "math":"<m:sSub>...</m:sSub>" (x with subscript i) and the "Mean " run style holds
"lineHeight":15. Before the fix both fields were dropped by the JSON writer, so a
JSON->DOCX replay lost the equation structure (0 <m:oMath>) and the line height.
Converting input.json onward to DOCX must contain exactly one <m:oMath> holding the
subscript and <so:lineHeight so:val="300"/> (15pt in twips) on the first run. A math
value holding markup outside the Office Math namespace (for example a closing
</m:oMath> followed by WordprocessingML) is refused with an IOException.
