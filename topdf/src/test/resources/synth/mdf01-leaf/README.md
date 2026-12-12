# mdf01-leaf synth fixture

Leaf-block fidelity cases for Markdown to HTML/PDF conversion:
a YAML block scalar whose indented content lines look like front-matter
fences, display math opened with content on the `$$` line, and a fenced
math block whose info string is separated by a tab.

- `input.md` is the source document.
- `output.html` is the expected body HTML produced by
  `MarkdownPage.html` (compared by `Mdf01LeafBlocksTest`).
- The same test converts `input.md` to PDF and checks the extracted text:
  the heading and closing paragraph are present, and neither the
  block-scalar content nor a literal `$$` leaks into the document.

On the unfixed code the indented `---` inside the block scalar ends the
front matter early, `$$ x^2` stays a literal paragraph, and the tabbed
math fence stays a code block, so the comparison fails.
