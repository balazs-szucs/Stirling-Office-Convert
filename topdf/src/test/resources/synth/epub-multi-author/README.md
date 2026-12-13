# EPUB with several dc:creator elements

`input.epub` carries three `dc:creator` elements — "Jane Q. Doe",
"Alan Z. Smith" and a repeat of "Jane Q. Doe" — plus one `dc:title`.

Before the fix, `EpubBook.read` took only the first creator
(`text(opf, "dc|creator, creator")` via `selectFirst`), so the PDF it
produced named only Jane Q. Doe as author and Alan Z. Smith vanished.
The FB2 and MOBI/AZW3 readers already joined every author with " & "
(`Fb2Book.authors`, `MobiHeader.text`); the EPUB reader now does the
same, de-duplicated.

`fixed-output.pdf` is `input.epub` converted with the fixed reader:
its document information names the author
"Jane Q. Doe & Alan Z. Smith" and keeps the title "The Modular Harbor".

A creator refined to a non-author role (`meta property="role"`
`edt`/`trl`/…) is not named as author; if every creator is refined
away, all creators are named rather than none.

Discriminating test: `EpubToPdfTest.everyCreatorIsNamedAsAuthor`
(two creators joined; a repeated creator named once; one creator
unchanged; no creator stays null; an `edt`-refined creator excluded).
