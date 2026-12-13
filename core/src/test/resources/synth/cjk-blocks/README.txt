cjk-blocks -- Bopomofo and compatibility ideographs as CJK (synth trio)
=======================================================================

input.txt   One code point per line: U+3105 (Bopomofo), U+31A0
            (Bopomofo Extended), U+F900 (CJK Compatibility Ideographs),
            plus controls U+4E2D (CJK Unified Ideographs), U+AC00
            (Hangul Syllables) and U+0041 (Latin).

output.txt  Expected RunBuilder.isCjk result per input line, in order.
            Hangul Syllables stay false on purpose: isCjk also feeds
            RunBuilder.unspaced, and Korean text joins across lines at
            eojeol (space) boundaries, so a Hangul syllable must not
            become unspaced here.

Why         U+3105, U+31A0 and U+F900 are East Asian Wide ideographic
            letters (full-em advance, break anywhere). The same
            codebase already treats them as CJK elsewhere: the DOCX
            line breaker range test includes F900 to FAFF and the
            2E80 to 9FFF range that covers 31A0, and the script census
            puts Bopomofo in the East Asian group. Before the fix the
            run builder missed all three points above, so Bopomofo
            lines gained a spurious space where they joined, and
            compatibility ideographs did not count as East Asian for
            hanging punctuation. CjkBlockJoinTest covers both effects
            in addition to this table.
