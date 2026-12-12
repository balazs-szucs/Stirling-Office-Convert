Input: HTML page declared at 1000 by 600px with orientation and height media markers and a vh margin paragraph.
Output: PDF made with this branch CLI from input.html.
Expect LANDONLY, SHORTONLY and RANGEHONLY present, PORTONLY and TALLONLY absent, and SecondPara in the lower half.
Run: java -jar stirling-office-convert-cli.jar input.html -o output.pdf
