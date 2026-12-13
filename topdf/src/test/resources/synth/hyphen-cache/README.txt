Synth fixture for the hyphenation cache (FD129).

input.html  HTML (lang=en) with hyphens:auto at 150pt measure and 12
            identical paragraphs of long English words, so line breaking
            repeatedly hyphenates the same vocabulary.
output.pdf  PDF produced from input.html by OfficeToPdf with default
            options. PDF bytes embed creation timestamps, so equality is
            judged on extracted text, not raw bytes.

HyphenatorCacheTest.synthFixtureRoundTrips converts input.html and
asserts the extracted text equals output.pdf and contains
hyphenated line breaks. The same class asserts the en_US/en_GB
dictionaries are parsed once per language per JVM (load counter) and
that hyphenation points are computed once per distinct word and
reused across conversions, including from parallel threads.
