# jbig2-content-guard fixture
`input.pdf`: page 1 content is a fake JBIG2Decode stream; page 2 has plain text.
`output.txt`: produced by this branch CLI jar converting `input.pdf` to text.
Expected: conversion finishes quickly, page 1 stream is left out whole, page 2 text survives.
Covered by `StreamGuardImageFilterTest`.
