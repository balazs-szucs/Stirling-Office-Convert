pdfa-check synthetic fixture
============================

input.pdf - hand-written plain PDF 1.4 (same reduced killer pattern as
the pdfa honest-claim fixture): two standard-14 fonts, /F2 Courier shown
with a malformed array operand to Tj, so a strict usage scan cannot read
its codes and an unembedded /F2 would slip past a naive claim.

output.txt - branch CLI output: `office-convert --pdfa-check 2b input.pdf`
run headless from the :cli:jar built on this branch; captures stdout,
stderr and the exit code. Check-only mode writes no file.
