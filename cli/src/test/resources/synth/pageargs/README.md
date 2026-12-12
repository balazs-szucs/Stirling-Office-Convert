# pageargs fixture
`input.pdf`: two-page PDF, one readable line per page.
`output.txt`: produced by this branch CLI jar with `--pages 1-2`.
Expected: both page lines convert; an explicit page 0 is rejected by the same parser (see test).
Covered by `ArgsTest`.
