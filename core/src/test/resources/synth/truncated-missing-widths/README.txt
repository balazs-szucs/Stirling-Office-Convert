One page, one Type0 font with no /W array and no embedded font program - what a PDF
truncated at 80% leaves behind when the producer wrote /W and the font file near the
end of the file (Word does). Two text blocks at absolute positions: "Hello" at x=70,
"World" at x=97.5, where Hello ends.

With the default width (1000) for every glyph, "World" falls inside Hello's wrongly
advanced span and x-order reads "HelWloorld". Recovering Times metrics restores the
written order. Open input.pdf: HelloWorld. Convert to .txt: out.txt.
