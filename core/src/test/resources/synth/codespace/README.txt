Synthetic ToUnicode codespace probe (FD517).

One Type0 font whose /Encoding and /ToUnicode CMaps declare the same mixed
codespace:

  1-byte codes:  <00>..<7F>
  2-byte codes:  <0000>..<00FF>, <8141>..<815A>

The two-byte ranges overlap the one-byte range in value, and the integer 0x41
exists at both lengths (<41> -> P, <0041> -> Y), so a decoder that guesses a
code's length from its integer value, or that takes the shortest codespace
match instead of the longest, garbles lines 1-2.

Shown strings (hex content bytes, intended segmentation, expected text):

  line 1: 00 41 | 42 | 00 43 | 44                    Y Z W V
  line 2: 41 | 81 42 | 43 | 81 44                    P a S Q
  line 3: 81 41 81 42 81 43 | 45 46 47               X a Z m n o

Line 3 also carries overlapping mappings in /ToUnicode: a bfrange
<8141>-<8143> -> X Y Z is overridden for <8142> by a later bfchar -> a
(later entry wins), and a one-byte array bfrange <45>-<47> -> [m n o].

input.pdf was generated with PDFBox from LiberationSans (not embedded) by
writing the font's /Encoding and /ToUnicode streams as above and replacing
the page content with the raw hex strings shown. output.txt is the text
PdfToText must extract, one shown string per line.
