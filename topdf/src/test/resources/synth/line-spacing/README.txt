DOCX line spacing modes (FD270)
===============================

input.docx : synthetic DOCX, Liberation Sans 10 pt throughout (single line
             height 11.5 pt), Letter, docDefaults after=0 line=240 auto.
             Each labelled section is a paragraph pair whose baseline pitch
             (second word y minus first word y in output.pdf) is asserted
             by DocxLineSpacingTest.theSynthFixtureKeepsEveryModesPitch.
output.pdf : same input converted by the fixed :topdf converter.

Sections and expected pitches (pt):
  AutoSingle          w:line=240 auto            pitch 11.5  (Aone->Atwo)
  AutoDouble          w:line=480 auto            pitch 23.0  (Bone->Btwo)
  ExactTwenty         w:line=400 exact           pitch 20.0  (Cone->Ctwo)
  ExactTen            w:line=200 exact           pitch 10.0  (Done->Dtwo)
  LeastTwenty         w:line=400 atLeast         pitch 20.0  (Eone->Etwo)
  LeastTen            w:line=200 atLeast         pitch 11.5  (Fone->Ftwo, text taller than minimum)
  PairMergeMax        after=480 then before=240  pitch 35.5  (Gone->Gtwo, max not sum)
  ContextualLower     after=240, next before=240 with w:contextualSpacing
                                             pitch 11.5  (Hone->Htwo, before subtracted from net gap)
  BeforeLines         beforeLines=100            pitch 23.5  (Ione->Itwo, 1 line = 12 pt)
  AutoZeroSingle      w:line=0 auto              pitch 11.5  (Jone->Jtwo, zero multiple means single)
  ExactUnit           w:line="20pt" exact        pitch 20.0  (Kone->Ktwo, unit-suffixed values parse)
  StyleExactDirectAuto style Ex exact 400, direct auto 240
                                             pitch 11.5  (Lone->Ltwo, direct overrides style)

Notes from probing (ours vs ECMA-376 spacing text and LibreOffice):
- Space before/after merge to the maximum, per spec (LibreOffice sums; not followed).
- beforeLines wins over before when both are present, per spec text
  ("@before is ignored if @beforeLines is specified"); LibreOffice does the opposite.
- Contextual spacing subtracts the contextual paragraph's own before/after amount
  from the net gap, never below zero (upper case is FD225; lower case fixed in FD270).
- Exact-line baselines sit at 80% of the line height, matching LibreOffice/Word.
