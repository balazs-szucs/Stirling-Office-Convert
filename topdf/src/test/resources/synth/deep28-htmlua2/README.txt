Input: HTML with large serif parent text and form controls inside it.
Output: PDF made with this branch CLI from input.html.
The button uses the small UA font; the font:inherit button stays large.
Run: java -jar cli.jar input.html -o output.pdf
