Input CBZ holds three pages stored out of order: a portrait PNG, a landscape
JPEG spread, and a portrait PNG, plus a ComicInfo.xml (Title "Spread Fixture",
Writer "Fixture Writer").
Output PDF was made from the input CBZ with the CLI jar on this branch
(office-convert input.cbz -o output.pdf).
The PDF has one picture per page in natural page order (red portrait, green
spread, yellow portrait), the spread on an A4 landscape page filled to its
28pt content width, and the ComicInfo title and writer as PDF metadata.
The same shapes are generated in memory by CbzBookTest
(landscapeSpreadFillsTheLandscapeWidthAndTheNextPortraitStaysPortraitWidth).
