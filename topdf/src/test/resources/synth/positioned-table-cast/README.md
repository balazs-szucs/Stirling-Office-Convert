# positioned-table-cast

Minimized reproduction for a ClassCastException in HTML-to-PDF conversion.

## Defect
`Positioned.box()` collects the contents of an absolutely-positioned element with an
inner `Flow` whose sink cast every emitted block to `Paragraph`. Flow also emits
`model.Table` blocks (a sized block container is laid out as a one-cell box table),
so such content crashed conversion with:

```
ClassCastException: class ...model.Table cannot be cast to class ...model.Paragraph
    at stirling.software.officeconvert.topdf.html.Positioned.lambda$box$0(Positioned.java:179)
```

Found by sweeping web-platform-tests print/fragmentation CSS tests against the
all-fixes jar: 41 files (css-break abspos/clipping/overflow-clip/transform family,
css-page fixedpos/monolithic-overflow, css-sizing, css-writing-modes) failed with
this signature. On `origin/main` the same cast is latent (Flow's `boxed()` declines
boxes inside cells, and the positioned inner flow is a cell); it becomes reachable
as soon as empty containers inside cells are boxed (the all-fixes `isBox` change).
The fix handles both sealed `Block` subtypes in the sink.

## Fix
`Positioned.box()`: switch on the emitted block - `Paragraph` is added as before;
`Table` contributes `flatParagraphs()` (cell text survives; box borders inside an
absolutely-positioned TextBox cannot be represented and are dropped, which beats
losing the whole document).

## Files
- `input.html` - minimized human-openable input (open in a browser to view).
- `output.pdf` - conversion of `input.html` with the fix applied (1+ pages,
  in-flow text present; the two green squares are backgrounds of the sized blocks).
- Regression test: `PositionedTest.absoluteBoxContainingSizedBlocksDoesNotCrash`.
