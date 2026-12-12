CSS value cache synth fixture for HTML to PDF conversion.

input.html holds 240 styled items: most rows repeat the same colour, length,
opacity and border values; every tenth row uses unique values; every fifth
block of twenty uses em lengths as a context control. output.pdf is the
conversion of input.html produced by the :topdf converter.

The behaviour under test is CssValueCacheTest: repeated context-free values
(colours, alpha, opacity and absolute lengths such as px, pt, mm) are parsed
once per distinct string and reused, while em, rem, percent and calc()
lengths are parsed fresh for their context. The cache is bounded per thread.
