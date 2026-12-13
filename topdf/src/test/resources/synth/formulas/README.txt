Synth formulas trio (FD494)
============================

Files
-----
input.xlsx  Hand-built workbook (see subagents/fd494-formulas/make_trio.py in the
            originating worktree). One sheet "Data", rows 2-4:
            Apple 30 x 2.5, Banana 5 x 4, Cherry 12 x 1.
output.pdf  The same input converted with :topdf (OfficeToPdf). Regenerate by
            converting input.xlsx; the FormulasSynthTest asserts the same facts
            below instead of comparing PDF bytes (PDF output is not byte-stable).

What the input proves
---------------------
1. Cached results removed: columns D (TotalNoCache, =B*C) and E
   (LookupNoCache, =VLOOKUP(...)) carry <f> but NO cached <v>.
   The XLSX reader never evaluates cell formulas, so D and E render EMPTY.
   Column F (TotalCached) carries the same formulas WITH cached <v>
   (75 / 20 / 12) and renders those values. A recalculating reader would
   fill D/E; this converter intentionally does not recalculate cells.
2. Conditional-formatting expression rules ARE evaluated by CfFormula:
   - A2:A4  VLOOKUP($A2,$A$2:$C$4,2,FALSE)>15
       Apple (Qty 30) gets the red dxf fill; Banana/Cherry do not.
   - B2:B4  AND(B2>AVERAGE($B$2:$B$4),ROUND($C2,0)>=2)
       Apple (30 > avg 15.67, ROUND(2.5)=3) gets the green dxf fill.
   - C2:C4  IFERROR(1/$B2,0)>0.05
       Banana (1/5=0.2) and Cherry (1/12=0.083) get the red fill; Apple does not.
   Before FD494, VLOOKUP/AVERAGE/ROUND/IFERROR were unsupported and none of
   these fills was applied (the rules parsed to null and were skipped).

Assertions
----------
topdf/src/test/java/stirling/software/officeconvert/topdf/xlsx/FormulasSynthTest.java
converts input.xlsx and samples rendered pixels left of "Apple"/"Banana"
plus the extracted text (cached 75 present, no-cache totals absent).
