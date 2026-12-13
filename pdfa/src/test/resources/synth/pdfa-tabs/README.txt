FD551 page tab order + structure repair at PDF/A-4 (synthesized, FD492 G9).

input.pdf: one tagged page (MCID 0, text "Hello") with four defects at once:
  - page /Tabs /A (UA-2-legal, UA-1-illegal; a plain converter preserves it),
  - elem0's /P points at the StructTreeRoot instead of its /K parent (Document),
  - elem0 and elem1 both claim MCID 0 in /K on the same page (duplicate claim),
  - ParentTree Nums [0 [elem1] 7 [elem0]] (key 0 names the loser, key 7 is stale),
  and no catalog /Lang (the Document element carries /Lang (en-GB)).

Converting input.pdf with PdfToPdfA must set /Tabs /S on the page at every
PDF/A level, unlink elem1's duplicate /K kid, reset elem0's /P to Document,
infer the catalog /Lang from the structure and rebuild the ParentTree as
[0 [elem0]] only. output.pdf is that conversion to PDF/A-4 produced by the
fixed build; PdfaTabsTest converts input.pdf again at PDF/A-4 and PDF/A-2a,
asserts the repaired shape plus veraPDF compliance at both levels, loops
every level for /Tabs, and checks an untagged control gains no /Tabs.
