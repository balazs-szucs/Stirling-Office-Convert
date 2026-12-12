# Cascade: `:where()` / `:is()` / `:not()` specificity

`input.html` is one small page; `output.pdf` is its reference print rendering
(Google Chrome 158 headless, `--print-to-pdf`, no header/footer). Open both.

Expected ink per line (CSS Cascading 5 §6.1, Selectors 4 specificity):

| Line | Text | Rules | Winner |
|------|------|-------|--------|
| 1 | `WhereAloneAa` | `:where(#w1){color:red}` alone | red |
| 2 | `WhereZeroAa` | `:where(#w2){color:red}` vs `p.t2{color:blue}` | blue: `:where()` and its arguments add 0 |
| 3 | `IsMaxAaBb` | `:is(.a3,.b3){color:red}` vs `p.a3{color:blue}` | blue: `:is()` pads to its most specific argument (0,1,0) < (0,1,1) |
| 4 | `NotMaxAaBb` | `p:not(.a4,.b4){color:red}` first vs `p.c4{color:blue}` | blue: both (0,1,1); the later rule wins on order |

Before the fix, line 1 rendered black (the selector parser has no `:where()`,
so the rule was dropped), and lines 3–4 rendered red (argument specificities
were summed instead of maximised). Line 2 was blue for the wrong reason
(the `:where()` rule never matched).

The discriminating test is
`CssTest.whereIsNotSpecificityFollowsTheSpec`, which asserts the cascaded
`color` for the same four shapes plus `:is(#nope,.a)` (an unmatched argument
still sets `:is()` specificity, so red wins there).

Reproduce the comparison: convert `input.html` with the converter and with
Chrome `--print-to-pdf`, render both at 72 dpi with `mutool draw -r 72`, and
compare the dominant ink colour of each line.
