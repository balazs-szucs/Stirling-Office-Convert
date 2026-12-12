Input: EPUB whose toc nav labels disagree with the chapter headings.
Output: PDF made with this branch CLI from input.epub.
The PDF outline follows the nav toc: labels, nesting, and targets.
Run: java -jar cli.jar input.epub -o output.pdf
