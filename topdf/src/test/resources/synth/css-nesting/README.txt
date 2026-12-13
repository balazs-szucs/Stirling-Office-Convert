Synthetic fixture for CSS nesting rules and :nth-child(an+b of S) (FD449).

input.html exercises:
- nested rules with & substitution (& h2, &.push > .row), a leading-combinator
  relative selector (> .row) and an implicit descendant nested selector;
- :nth-child(odd of .item) and :nth-child(2 of .item) where .note siblings are
  interleaved, so only siblings matching .item are counted.

Expected computed styles (verified against Chrome headless --dump-dom +
getComputedStyle): AlphaOne and AlphaThree are the 1st and 3rd .item siblings
(odd, coloured #b00030); AlphaTwo is the 2nd .item sibling so its margin-top
pushes it below NoteA; NestedRow is a .row child of .card.push so its nested
margin-top pushes it below NestedHead. CssNestingTest asserts both the
computed styles and these printed gaps (word Y positions in the PDF).

output.pdf is input.html converted with the :topdf HTML converter
(OfficeToPdf.convert). Regenerate it after changing input.html or the
converter, and keep it readable: CssNestingTest.synthOutputPdfIsReadable
checks that it is a PDF whose text still contains NestedRow and AlphaOne.
