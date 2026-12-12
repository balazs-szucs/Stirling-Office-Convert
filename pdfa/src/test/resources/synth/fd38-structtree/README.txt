FD38 StructTree parent/child repair (synthesized, not a corpus specimen).

input.pdf: one tagged page (MCID 0, text "Hello") whose structure tree has three
defects at once:
  - ParentTree Nums [0 [elem0] 7 [elem0]]: key 7 is stale (no page or annotation
    uses StructParents/StructParent 7).
  - elem0 and elem1 both claim MCID 0 in /K on the same page (duplicate claim;
    the ParentTree can only name one owner).
  - elem0's /P points at the StructTreeRoot instead of its /K parent (Document).

Converting input.pdf to PDF/A-2a with PdfToPdfA must repair all three: the loser's
duplicate /K kid is unlinked, elem0's /P is reset to its actual parent, and the
ParentTree is rebuilt from the surviving claims ([0 [elem0]] only). output.pdf is
that conversion produced by the fixed build; StructTreeRepairTest converts
input.pdf again and asserts the repaired shape plus veraPDF PDF/A-2a compliance.
