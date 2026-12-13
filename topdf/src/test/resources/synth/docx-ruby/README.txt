DOCX ruby annotations (w:ruby / w:rubyPr / w:rubyBase / w:rubyText) -> PDF

input.docx  Hand-built DOCX (WordprocessingML body) with four ruby cells:
            furigana over kanji (center), pinyin over hanzi (center, wider
            than its base), furigana (left aligned) and a distributed
            annotation, at rubyPr size 12 half-points (6 pt) over 12 pt base.
output.pdf  The same document converted with :topdf (OfficeToPdf).

Expected: each annotation is set at the smaller ruby size above its base
text, centred (left/distribute per rubyAlign), on a line that grows upward;
the base keeps the sentence baseline and its place in reading order. Before
this fixture both texts were not kept: only the base was rendered and the
ruby text was dropped.
