ABBYY-shaped composite font: ToUnicode is correct, embedded cmap is shuffled.
input.html shows the line the discriminating test draws with a shuffled cmap.
BrokenTextMapTest.compositeFontWithCorrectTextMapAndShuffledCmapKeepsItsText asserts it.
output.pdf was made from input.html by this branch's CLI.
