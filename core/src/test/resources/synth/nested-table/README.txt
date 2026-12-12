Nested ruled table fixture.
input.pdf: outer ruled frame (2 rows x 1 col) whose second cell holds an inner
ruled 2x2 grid; first outer row has ordinary text.
Before fix: outer frame lost - only the inner 2x2 table survived at top level
(1 table, 0 nested; LO pixel diff 0.65% because borders/text coincide roughly).
After fix: 2 tables, 1 nested inside the outer second cell (structure survival
0% -> 100%); LO pixel diff 1.56% (border positions shift a few points in LO).
In-code test: NestedTableTest (PDFBox-built equivalent, zip/XML assertions).
