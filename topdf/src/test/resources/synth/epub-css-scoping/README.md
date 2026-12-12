# EPUB CSS scoping fixture

Hand-built EPUB (EPUBCheck clean) exercising CSS scoping in `EpubBook`:

- Chapter one has an embedded style with `.cascm{display:block}` followed by a
  linked sheet with `.cascm{display:none}`, so document order decides:
  `ORDERSECRET` must stay hidden.
- The linked sheet starts with `@import "imported.css"`, whose
  `.imported{display:none}` must hide `IMPORTSECRET` after inlining.
- The linked sheet has `@layer base{.layered{display:none}}` in chapter one;
  `LAYERSECRET` must stay hidden there, while the same class in chapter two
  (which links no layer sheet) stays visible, proving the rule did not leak
  across chapters.
- An embedded `:root .rootsecret{display:none}` rule must hide `ROOTSECRET`;
  `:root` maps to the chapter wrapper section.

`output.pdf` is the conversion with the fix: extract its text and confirm none
of the `*SECRET` lines appear, while both chapters' visible text does.
Regression tests: `EpubToPdfTest.chapterSelectorsAreScoped`,
`EpubToPdfTest.aLinkedSheetAfterAnEmbeddedStyleWinsOverIt`,
`EpubToPdfTest.importedSheetsAreInlinedWithTheSheetThatImportsThem`,
`EpubToPdfTest.importedSheetMediaConditionsArePreserved`, and
`EpubToPdfTest.synthCssScopingFixtureConvertsAsDocumented`.
