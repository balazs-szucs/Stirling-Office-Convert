KF8 structural trio (FD373)
===========================

input.pdf   Three pages (Alpha Chapter / Beta Chapter with a red picture /
            Gamma Section), title "FD373 Structural Trio", author
            "FD373 Author", catalog language English.
output.azw3 The fixed converter's AZW3 for input.pdf. Reference snapshot
            only: PDB timestamps make byte-for-byte comparison unsuitable,
            so Kf8StructuralTest re-converts input.pdf and asserts the
            structural invariants below on the fresh output and on this
            snapshot.

Invariants (MOBI record 0, offsets from the record start):
  80   first non-book record == 248 (fragment/chunk index record)
  92   locale == 9 (English primary language id)
  108  first image record points at a picture resource, never -1 here
  242  extra flags (u16) == 3: multibyte-char trailing + TBS trailing
       byte sequences present because the book has a table of contents
  16   of the fragment index header record (INDX type 0) == 2
  EXTH 129 names the cover as kindle:embed:<resource>

Regenerate output.azw3 from this worktree with the fixed build:
  ./gradlew :cli:jar
  java -jar cli/build/libs/stirling-office-convert-cli.jar \
      core/src/test/resources/synth/kf8-structural/input.pdf \
      -o core/src/test/resources/synth/kf8-structural/output.azw3 --overwrite
