# empty-user-password fixture
`input.pdf`: owner-only encrypted PDF (empty user password, owner password set) with one text line.
`output.txt`: produced by this branch CLI jar with no password given.
Expected: the file opens with the empty user password and the text line converts to `output.txt`.
Covered by `EncryptedOpenTest`.
