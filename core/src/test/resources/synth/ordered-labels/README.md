# Ordered lists with non-decimal markers

`input.pdf` (open it) contains three consecutive ordered lists with no
paragraph between them: `a. b. c.`, `i. ii. iii.`, and `(1) (2)`.

Expected `output.md` structure:

- One `#` heading: "Ordered Label Shapes".
- Three separate decimal ordered lists. Markdown has no letter, roman or
  parenthesised ordered markers, so each list is renumbered `1. 2. 3.`
  (the first item's number is preserved as the list start).
- A blank line separates each list, so a renderer starts a new list at
  `1.` instead of continuing the previous list's numbering.

Before this fix the markers were written as bullets (`- a. Alpha first
item`), which misclassified ordered lists as bullet lists.
