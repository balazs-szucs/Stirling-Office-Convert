# pwecho fixture
`input.pdf`: user-password encrypted PDF (password in the test command below, not in the output).
`output.txt`: produced by this branch CLI jar with `--password` given as a plain space-separated value.
Expected: the text line converts; error messages on this branch quote only option names, never `=value` text.
Covered by `PwdEchoTest`; password is `secret123`.
