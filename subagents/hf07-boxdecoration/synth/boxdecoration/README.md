# hf07 fixture trio — box-decoration-break clone

- `soc-before.html` — real SOC `HtmlWriter` output before the fix (no box-decoration-break
  declaration; the CSS initial `slice` applies). Identical to after-text minus the clone declaration.
- `soc-after.html` — real SOC `HtmlWriter` output after the fix:
  `-webkit-box-decoration-break:clone;box-decoration-break:clone;` on the bordered/filled text box.
- Chrome 158.0.8127.108 headless `--print-to-pdf`, sampled @50dpi (pdftoppm + PIL, `work/sample-fx.py`).
  Magenta (#ff00ff) border rows per page (page height 237px @50dpi); green (#00ff00) = background count @mid-row:

| Page | before (slice) | after (clone) |
|---|---|---|
| 1 | rows 24-25 (top only), green 341 | rows 24-25 + 215-216, green 341 |
| 2 | none, green 330 | rows 20-21 + 215-216, green 329 |
| 3 | none, green 326 | rows 20-21 + 215-216, green 326 |
| 4 | rows 67-68 (true bottom only), green 0 @mid | rows 20-21 + 98-99, green 0 @mid |

Before: break edges carry no border (box looks cut open). After: every fragment is closed and
reopened with its own border; the background paints on every fragment in both.
