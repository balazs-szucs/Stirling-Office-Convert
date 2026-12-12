# chr09 — form controls in Chromium print vs ours (Controls.java)

- Worktree: `~/IdeaProjects/wt-chr09-soc`, branch `fix/chr09-form-controls`, base `f841530f` (SOC main).
- Reference: Google Chrome 158.0.8127.108 headless `--print-to-pdf --no-pdf-header-footer`.
- Ours: probe test converting the same fixture through `OfficeToPdf` (probe run logged to
  `PROBE …` lines; probe file removed after evidence capture, fixture + numbers kept here).
- Fixture: `forms.html` (30 labelled rows, `@page` A4). Both PDFs rasterised at 150 dpi
  (`pdftoppm`), rows compared by ink coverage / ink bbox / dominant colours, anchored on each
  PDF's own label positions, plus visual crops. Ours ignores the fixture's 230px label column,
  so absolute x differs per renderer; row bands are per-PDF.

## Blink sources

- UA sheet `third_party/blink/renderer/core/html/resources/html.css` (chromium mirror, main):
  - `input` (l.496–512): `appearance:auto`, padding `1px 0`/`1px 2px`, border
    `2px inset light-dark(#767676,#858585)`, `background-color: Field`. Text-like types keep this;
    `input[type=hidden/image/file]` (l.795) get `appearance:none`, `border/background initial`.
  - Buttons (l.948–990): `input[type=button/submit/reset]`, `::-webkit-file-upload-button`, `button`
    share `padding:1px 6px; border:2px outset ButtonBorder; background-color:ButtonFace;
    color:ButtonText; text-align:center` (AppearanceBase branch: `1px solid currentColor`,
    transparent bg, `0.5em` radius — Chrome 158 default appearance still looks like the classic
    outset button in print crops).
  - Checkbox/radio (l.811–931): native theme parts; checked paints AccentColor (empirically
    `#0075FF`-ish blue fill, white check on macOS). `border-radius:50%` only under AppearanceBase.
  - `select` (l.1309–1320): `background-color:Field; border:1px solid #767676; border-radius:0`.
    Listbox selected option (l.1373): `#cecece` unfocused — ours already matches (`SELECTED_GREY`).
  - `input[type=color]` (l.1171): `50px×27px`, `1px solid ButtonBorder`, inner swatch
    `::-webkit-color-swatch` (l.1240) carrying the value colour.
  - `meter` (l.1499): `5em×1em`, bar + optimum/suboptimum/even-less-good gradients
    (l.1539–1640, greens/yellows/reds), and `print-color-adjust:exact` on all meter parts
    (l.1643, crbug 41198413) so the bar survives print without backgrounds.
  - `progress` (l.1680+): `10em×1em`; UA bar `gray`, value `green` in the sheet, but the macOS
    native theme paints the value in AccentColor blue (empirical crop 19). Indeterminate animates
    on screen; print captures one frame.
  - Disabled (l.1051–1075): faded `rgba(239,239,239,.3)` bg / `rgba(16,16,16,.3)` text.
  - Placeholder (l.618): `#757575` — ours matches (`PLACEHOLDER_GREY`).
- Theme logic `third_party/blink/renderer/core/layout/layout_theme.cc`:
  `AutoAppearanceFor` (l.87) maps element→native part (`kMeter` l.95, `kProgressBar` l.98,
  menulist vs listbox for select, input via `HTMLInputElement::AutoAppearance()`).
  `AdjustAppearanceWithElementType` (l.217) + `AdjustAppearanceWithAuthorStyle` (l.206):
  author-styled controls (`IsControlStyled`, l.491: author bg/border on button/progress/meter/
  menulist) lose the native appearance (`kNone`, menulist→`kMenulistButton`), so only author
  border/background paint. `appearance:none` on a checkbox therefore prints the author box with
  **no checkmark** (crop 23: red border only).

## Verdicts per control (Chrome print vs ours, pre-fix unless noted)

| Row | Chrome print | Ours | Verdict |
|---|---|---|---|
| 01 text value | thin `#767676` inset box ≈130pt wide | AcroForm text field, black 0.75pt border, 240pt wide | box ✓, border/width ✗ |
| 02 placeholder | `#757575` hint in box | same grey, boxed | ✓ (width ✗ as 01) |
| 03 password | `••••••` in box | `••••••` in AP + password field | ✓ |
| 04 email/number | text boxes | text fields, values kept | ✓ shape |
| 05 search | text box (cancel btn opacity 0) | text field | ✓ |
| 06 checkbox | blue accent fill + white ✓ / grey-border white box | black outline + black ✓ stroke (AP `mark()`) | shape ✓, colour ✗ |
| 07 radios | blue ring + blue dot / grey ring | black ring + black ● | shape ✓, colour ✗ |
| 08 select single | white Field box, `#767676` border, ▼ arrow, fit-to-widest | **lightgrey fill, 0.25em radius, 240pt, no arrow** | ✗ → **fixed** (arrow still absent) |
| 09 select multiple | white listbox, `#cecece` selected rows | lightgrey wash, selected rows `#cecece` ✓, height fixed 3.6em ignoring `size` | bg ✗ → **fixed**; height ✗ residual |
| 10 textarea | inset box, 24 cols | multiline field, cols honoured | ✓ |
| 11–12 buttons | ButtonFace `#EFEFEF`, outset border, centred | `#D3D3D3` lightgrey, black solid border, rounded | bg ✗ → **fixed**; border style ✗ residual |
| 13 file | “Choose file” button + “No file chosen” | empty 240pt text box | ✗ (kind collapses to text) |
| 14 range | slider track + accent thumb | text field showing `70` | ✗ |
| 15 color | 50×27 swatch `#336699` | text field showing `#336699` | ✗ |
| 16 date | segmented locale text `01/15/2026` | text field with raw `2026-01-15` | ✗ format |
| 17 meter mid | green optimum bar 60% + grey track | **fallback text `60%` only, no bar** | ✗ missing (`meter` ∉ `Controls.TAGS`) |
| 18 meter low | red even-less-good bar 20% | fallback text `20%` only | ✗ missing |
| 19 progress det. | accent-blue bar 70% + light track | fallback text `70%` only | ✗ missing |
| 20 progress indet. | animated bar (one frame in print) | fallback text `50%` only | ✗ missing |
| 21 `appearance:none` text | box still bordered (UA border not gated on appearance; base-appearance branch gives 1px solid) | black-bordered box | ≈ (both bordered; ours thicker) |
| 22 `-webkit-appearance:none` submit | button-like base box | lightgrey rounded box | bg — **fixed** by ButtonFace change |
| 23 `appearance:none` checkbox + author red border | red border only, **no checkmark** | red border **+ black ✓** | ✗ checkmark must be suppressed |
| 24 `appearance:none` select + author border/bg | fit-content, square, author colours, no arrow | author colours ✓ but 240pt + rounded | width/radius ✗ → **fixed** |
| 25 styled text (author border/bg) | green border + `#ffeeaa` fill | same | ✓ |
| 26 disabled | faded bg/text/border | full-strength text/border; field flag readOnly only | ✗ no fading |
| 27 readonly | same print look as editable | same | ✓ print-wise |
| 28 image input | replaced image (blank here: 1×1 transparent gif) | **dropped entirely** (`NOT_DRAWN`) | ✗ missing |
| 29 checkbox `switch` | plain checkbox (switch feature off in 158 default) | plain checkbox | ✓ shape (colour as 06) |
| 30 hidden | absent | absent, no field | ✓ |

### “Text inputs as plain text” claim — not reproduced (PDF path)

Probe dump: every text-like input becomes a `PDTextField` widget (240×14.4pt pre-fix) whose
appearance stream carries the value/placeholder text, with the border/fill painted as the
control look; page text contains only labels and button captions. So in PDF output text inputs
are boxes+fields, not plain text. (In DOCX they are content controls per existing
`HtmlFormsTest.theWordPackageHoldsTheControlsAsContentControls`.) The real text-field deltas
are border colour/weight (black 0.75pt solid vs Blink `2px inset #767676`) and width
(generic 20em vs Blink's size-attr/`20ch`-ish ≈130pt at this font size).

## Fix (this branch, `Controls.java` only)

Native-theme defaults for button/select in `withDefaults`, plus menulist/listbox sizing:

1. `button`: background `lightgrey` → `#efefef` (ButtonFace). Radius/text-align unchanged.
2. `select`: background `lightgrey` → `white` (Field); drop injected `border-radius:0.25em`
   (Blink menulist `border-radius:0`). Author colours still win (`declared` applied after).
3. Width: select content width = widest choice label (measured via
   `textWidth`/`drawnWidth`, char-budget-guarded at 16k) + `1.1em` arrow reserve for a
   menulist, capped at available room — instead of the generic 20em text-field width.
   No arrow glyph drawn: `Inline.FormControl` has no arrow slot, and appending `▼` to the
   shown text would pollute the DOCX content-control text (same `shown` paragraph).

Evidence (probe, pre → post):

- s1 menulist widget: `240.0×14.4pt → 59.4×14.4pt`; s2 listbox `240→59.4`; ans `240→37.0`.
- Model fill: `0xD3D3D3 → 0xFFFFFF`, radius `0.25em→0` (new test below).
- Post-fix crops: white square fit-content boxes for rows 08/09/24; ButtonFace row 11.
- Discrimination: `HtmlFormsTest.aSelectIsWhiteSquareAndSizedToItsWidestOption` fails on
  pre-fix `Controls.java` (`COMBO sits on Field white, not lightgrey ==> expected: <16777215>
  but was: <13882323>`), passes with the fix.
- Suite: `./gradlew :topdf:test` BUILD SUCCESSFUL (8m23s, includes full `HtmlFormsTest`).

## Residuals (ranked, not in this fix)

1. **meter/progress render as fallback text** — needs two-tone bar support in
   `Inline.FormControl`/renderer (track + value); region colour logic per HTML spec
   (optimum/suboptimum/even-less-good) + `print-color-adjust:exact` is already the
   model in Blink's sheet. Both elements also absent from `Controls.TAGS`/`Flow` dispatch.
2. **file/range/color/date collapse to text fields** — kind mapping in `Controls.kind()`
   sends every non-checkbox/radio/button input to `text`. Blink prints a file button +
   “No file chosen”, a slider, a colour swatch, segmented date text.
3. **checkbox/radio checked colour** — ours black tick/dot; Blink macOS native theme fills
   AccentColor blue with white/black glyph. Touches `AcroForms.mark` + `Controls` fill.
4. **select arrow** — no model slot (see above); needs a theme-part flag on `FormControl`.
5. **default border** — `Controls.edge()` fallback is black 0.75pt solid for every control;
   Blink uses `#767676` (2px inset text fields, 1px solid menulist, 2px outset buttons).
6. **`appearance:none` checkbox still draws ✓** — suppress native mark when appearance is
   `none` (and more generally when `IsControlStyled` drops the native part).
7. **disabled fading** absent; **multiple-select height** ignores `size` attr (fixed 3.6em);
   **image inputs dropped** (`NOT_DRAWN`) instead of painting the replaced image.

## Commands

- Chrome: `Google Chrome --headless=new --print-to-pdf=chrome.pdf forms.html` (158.0.8127.108)
- Ours: `./gradlew :topdf:test --tests "*Chr09ProbeTest*" -i` (probe, then removed)
- Raster/diff: `pdftoppm -png -r 150` both PDFs; per-row ink/bbox/dominant-colour crop script.
- Fix verification: `./gradlew :topdf:test --tests "*HtmlFormsTest*"` and full `:topdf:test`.
