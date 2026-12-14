# okline fixture

No PDF is committed here: a literal newline in a committed file name breaks
checkouts and tools, so `OkLineTest` builds its newline-named fixture at test
time under its `@TempDir` (`line\nbreak.pdf`, plus a bad `bad\nname.pdf`).

Expected: conversion succeeds (or fails cleanly) and the OK/FAIL status line
stays on one line despite the newline in the name. Covered by `OkLineTest`.
