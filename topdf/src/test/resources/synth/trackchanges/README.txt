Synth DOCX: tracked changes shown in the final view.

input.docx  One document exercising, in order:
  inline w:ins and w:moveTo shown, w:del (w:delText) and w:moveFrom hidden,
  a bare w:delText run hidden
  a whole paragraph inside w:ins shown and inside w:del hidden
  bare runs and a bare paragraph between w:moveFromRangeStart and end hidden
  a table cell with w:ins shown and w:del hidden, and a row deleted by w:trPr/w:del
  a deleted paragraph mark joining JOINONE into JOINTWO
output.pdf  Converted from input.docx with the final-view fix applied
            (DocxTrackChangesTest#synthFixtureMatchesFinalView re-converts
            input.docx and checks the extracted text: FINALINS, FINALMOVETO,
            BLOCKINS, CELLINS and the kept text present, and GONEDEL,
            GONEMOVEFROM, BAREGONE, BLOCKDEL, RANGEDGONE, BLOCKRANGED,
            CELLDEL and ROWGONE absent).
