# ToUnicode CMap with a lying bfchar count

`input.pdf` is a synthetic document whose ToUnicode CMap declares
`00 beginbfchar` over ten mapping pairs (codes shifted so a reader that
ignores the map spells a different word). FontBox honours the count and
builds an empty map; MuPDF ignores the count and reads the pairs that are
present, recovering "CmapWords".

`expected.txt` is the text the fixed converter extracts from `input.pdf`
(TXT conversion).
