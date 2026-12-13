EUC-JP and EUC-KR inputs for the plain-text, CSV and Markdown converters.

Files:
- input-jp.txt    EUC-JP bytes: JIS X 0208 pairs, a line of SS2 halfwidth katakana
                  (8E B1-B5) and SS3 JIS X 0212 triples (8F A2 F1 = U+2116,
                  8F A2 EF = U+2122, 8F B0 A1 = U+4E02), then kanji CSV rows.
- input-kr.txt    EUC-KR bytes (KS X 1001 hangul syllable pairs), then hangul CSV rows.
- expected.txt    UTF-8 lines both inputs must decode to (JP lines, then KR lines).
- output-jp.pdf   input-jp.txt converted with the fixed converter (CLI unshrunk jar):
                  java -jar cli/build/unshrunk/stirling-office-convert-cli-unshrunk.jar \
                      input-jp.txt -o output-jp.pdf
- output-kr.pdf   input-kr.txt converted the same way.
- README.txt      this file.

The tests assert that both output PDFs still extract to the expected.txt lines, so
regenerating them after a converter change must not alter their text.

Regenerate the inputs from the decoded lines, e.g.
  python3 -c "import sys; sys.stdout.buffer.write((open('expected.txt',encoding='utf-8').read().splitlines()[0]+chr(10)).encode('euc_jp'))"
The authoritative byte sequences are the committed .txt inputs themselves; the tests
assert detection (EUC-JP, and x-windows-949 for EUC-KR) and that the decoded text and
the converted document body contain expected.txt lines, including the SS2/SS3 line.

Notes:
- Neither input has a BOM, so detection is by content: strict EUC decoding plus a
  plausibility score (kana/hangul/kanji frequency) that must beat both the other EUC
  decoding and the single-byte fallback. Ambiguous or tied samples keep the old
  windows-1252/1251/KOI8-R behaviour.
- EUC-KR is reported as x-windows-949: windows-949 decodes every KS X 1001 pair to the
  same character as EUC-KR and additionally accepts CP949 byte pairs from Korean
  Windows text. This matches MailCharsets, which maps a declared euc-kr charset there.
- Java's EUC-JP decoder handles both shift forms: 8E B1 -> U+FF71, 8F A2 F1 -> U+2116.
