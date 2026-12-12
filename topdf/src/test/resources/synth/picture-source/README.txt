hf14: <picture>/<source> and sizes/srcset selection at print density 1.

input.html (360pt page, 416px text width, data-URI PNGs only):
- <picture>: first <source media="(max-width: 10px)"> is green 200x50 (must not match);
  second <source media="(min-width: 100px)"> is blue 300x60 (must win);
  <img src> fallback is red 100x50.
- <img sizes="400px" srcset="red 100w, blue 400w, green 800w"> with src=red:
  slot 400px gives densities 0.25 / 1.0 / 2.0, so blue 400x100 must win.

output.pdf was generated from input.html with the fixed build:
  ./gradlew :cli:jar
  java -jar cli/build/libs/stirling-office-convert-cli.jar input.html -o output.pdf

Expected embedded images: exactly two, both blue, 300px and 400px wide.
Pre-fix the winners were the two red 100px images (picture/source ignored,
srcset ignored while src present). HtmlAssetsTest.synthPictureFixtureDrawsTheSourceAndSizedCandidates
converts input.html afresh and asserts the same two widths and colours.
