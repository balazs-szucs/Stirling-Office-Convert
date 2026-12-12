# lazy-page-seeding (ghfeat-perf)

Scaling fixture + bench for range-bounded seeding in `PageReader`.

- `gen_fixture.py <pages> <out.pdf>` - many-page PDF where every page
  carries its own Resources dict (own Type0 fonts + own CalRGB
  colours), modelling merged chapter PDFs.
- `SeedBench.java` - times `new PageReader(doc)` + `read(0, 0)`
  (first page only) in-process; prints wall and process-CPU ms per
  rep. Compile against the CLI fat jar:
  `javac -cp <cli-fat-jar> -d <out> SeedBench.java`
  Run: `java -cp <out>:<cli-fat-jar> SeedBench <fixture.pdf> 5`

Regression test: `core/src/test/java/.../extract/LazyRangeSeedingTest.java`
asserts pages outside the read range keep their un-adapted CalRGB
white point until they are actually read.

Measured (10,000-page fixture, load ~90–110, 5 reps/process):
baseline CPU median 129–135 ms/rep; candidate 2.0–2.5 ms/rep.
Full-range DOCX `word/document.xml` byte-identical.

Committed sample: `input.pdf` (20 pages from `gen_fixture.py`) and
`output.txt` (branch CLI text extraction of it).
