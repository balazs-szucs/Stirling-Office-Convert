Loose HTML page naming its stylesheet and two pictures by absolute
paths inside its own folder: pic-a as a file:// URL, pic-b as a plain
absolute path. __FD352_DIR__ in index.html is replaced by the test
with the temporary folder holding the copied page.

Expected (fixed-output.pdf, captured from the fixed converter): both
pictures drawn, and the paragraph the linked sheet hides is absent.
The test asserts picture count and text, not the PDF bytes (producer
dates differ per run).

Absolute references to files OUTSIDE the page folder stay refused;
that half is covered by HtmlAssetsTest with a generated page, since
an outside path cannot be part of a self-contained fixture.
