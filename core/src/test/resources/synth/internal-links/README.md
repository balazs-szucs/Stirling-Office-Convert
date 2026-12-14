# External, mail and internal page links

`input.pdf` (open it) has two pages. On page 1, three link annotations cover
whole lines: an `https://example.com/dash` link, a `mailto:` link, and an
internal GoTo link to page 2 ("Appendix Target").

Expected `output.md` structure:

- Three Markdown links, in source order: the external `https:` link, the
  `mailto:` link, and `[Jump to appendix page now.](#_Pg2)`.
- Then the page-2 heading `# Appendix Target` and its body line.

Before this fix the internal link was written as plain text (the fragment
was dropped), so the output had only two links.

Note: the writer preserves the `#_Pg2` fragment but, like the HTML writer,
does not emit page-anchor targets in the Markdown file.
