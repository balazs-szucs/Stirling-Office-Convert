# okline fixture
`input\nokline.pdf`: one-page PDF whose file name contains a newline.
`output.txt`: produced by this branch CLI jar converting that PDF to text.
Expected: conversion succeeds and the OK status line stays on one line despite the newline in the name.
Covered by `OkLineTest`.
