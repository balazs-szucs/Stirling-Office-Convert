A FictionBook 2 book with a bare DOCTYPE naming its DTD:

  <!DOCTYPE FictionBook SYSTEM "http://www.gribuser.ru/xml/fictionbook/2.0/FictionBook.dtd">

input.fb2 carries that declaration, an author and book title in title-info, one
section holding a paragraph with a footnote link, and the notes body the link
points to. calibre's FB2 input accepts the declaration; Stirling Office Convert
used to refuse the book outright ("The document has a DOCTYPE or entity
declaration ..."). It now converts, while a DOCTYPE with an internal subset
(entity declarations) stays refused.

output.pdf is input.fb2 converted by :topdf; its text reads "Doctype paragraph
text." and "The doctype footnote text.", with title "The Doctype Book" and
author "Anna Writer".

Regenerate output.pdf by converting input.fb2 with the :topdf converter (the
CLI writes input.pdf beside input.fb2), and see Fb2DoctypeTest for the
assertions behind this sample, including the internal-subset refusals.
