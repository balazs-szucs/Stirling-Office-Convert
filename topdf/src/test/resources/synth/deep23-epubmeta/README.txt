Input: EPUB with two dc:identifier values and unique-identifier pub-id.
Output: PDF made with this branch CLI from input.epub.
Its XMP dc:identifier is the pub-id UUID, not the ISBN identifier.
Run: java -jar cli.jar input.epub -o output.pdf
