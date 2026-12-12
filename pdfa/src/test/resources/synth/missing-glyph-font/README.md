# Missing-glyph font must not be compacted

input.pdf embeds a pyftsubset subset of Arial containing only the glyphs for
"SubsetInput " (with a space), but the page text is "SubsetInput Abc": codes
'A' and 'c' have no glyph in the program (codeToGID == 0).

Before the fix, PDF/A conversion renumbered those codes onto blank glyphs:
the characters vanished from SOC text extraction ("SubsetInput b") even
though the original extracted correctly. The fix refuses compaction when a
used code has no usable glyph, leaving the embedded program untouched.

Expected: `fixed.pdfa.pdf` keeps the full embedded subset font, MuPDF text
is "SubsetInput Abc", and SOC extraction matches the input.

Regenerate: convert input.pdf with `--pdfa 2b` from the fixed build.
