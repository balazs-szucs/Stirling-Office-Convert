DOCX comments (word/comments.xml + w:commentRangeStart/End) -> PDF annotations

input.docx  Hand-built DOCX: "beta" on page 1 carries comment 0 (Ann Author,
            two paragraphs) with comment 2 (Bob Reply) nested in the same
            range; "secondpage" on page 2 carries comment 1 (Cy Second);
            "resolvedword" carries comment 3 (Dee Done). The
            commentsExtended part links paragraphs 11111111 (comment 0),
            22222222 (reply to 11111111), 33333333 (comment 1) and marks
            44444444 done=1 (comment 3 resolved).
output.pdf  The same document converted with :topdf (OfficeToPdf).

Expected: one PDF Text annotation (/Subtype /Text) per open comment,
anchored on the page and at the start of its range, with the author as
the annotation title (/T) and the comment text as /Contents. The reply
is folded into its parent's annotation ("Bob Reply: Reply from Bob:
agreed.") rather than annotating the same range twice, and the resolved
comment makes no annotation. Before this fixture comments were dropped:
the ranges and the comments part were ignored and the PDF had no
annotations at all.
