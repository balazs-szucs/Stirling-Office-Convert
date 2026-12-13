HTML forms -> PDF synth trio (FD252)

input.html   Synthetic form page, one row per control kind. Row labels are
             literal text so page text can be checked row by row.
output.pdf   input.html converted by this project (OfficeToPdf) after the
             FD252 fixes. Regenerate by converting input.html to PDF; the
             HtmlFormsTest case synthHtmlFormsTrio... asserts the same
             values against a fresh conversion, so the snapshot cannot drift
             silently without that test noticing the behaviour change.

Oracle: Chrome 158 headless print-to-PDF of the same input (no header/footer).
Agreements the converter is held to:
  Text row        value shown in the field; placeholder shown only when the
                  value is empty; password value masked, never stored.
  Checkbox row    first box checked; checked="false" still checked (the
                  attribute's presence is what counts, as in HTML).
  Radio row       monthly checked; of the two "twice" radios only the last
                  checked one (TwiceB) is checked.
  Select row      menulist shows Alpha (first option is the default), then
                  "Beta label" (the selected option's label, export value
                  beta), then "Shown A" (the label attribute wins over the
                  option text). The empty select draws a small empty box.
  Select lists    size=3 is a listbox showing Size1..Size3 with Size2
                  selected - not a menulist. multiple shows all three
                  options with Multi1 and Multi3 selected.
  Textarea rows   one newline right after <textarea> is not part of the
                  value, so fd-ta-leading is "LeadingNL" and fd-ta-blank
                  keeps exactly one blank line before "AfterBlank". Lines
                  and the placeholder appear as written.
  Buttons row     submit without value reads "Submit", reset without value
                  reads "Reset"; explicit values win; the <button> element
                  shows its text ("Bold ElemBtn").

Known non-goals left as-is (documented in subagents/fd252-htmlforms/REPORT.md):
file/range/color/date/image inputs, the select dropdown arrow glyph, and
the generic text-field width.
