# ef18: KF8 CRES HD images dropped by PalmDatabase.picture() magic gate

Status: complete
Branch: fix/ef18-kf8-cres (wt-ef18-soc, origin/main 386b68f8), pushed to fork

## Diagnosis

`PalmDatabase.picture(int)` only accepted image magic at record offset 0:
JPEG `ÿØ` (FF D8), PNG, GIF8, BM. A CRES record wraps the high-resolution
image behind a 12-byte header (`CRES` + reserved u32 + header-length u32 =
12), so the payload magic at +12 missed the whitelist, `picture()` returned
false, and every caller dropped the record: the KF8 asset callback and cover
check in `Kf8Book`, the MOBI asset callback and cover check in `MobiBook`,
and the first-resource probe in `Kf8Book.resources()`.

External confirmation (read-only):

- KindleUnpack `lib/kindleunpack.py` `processCRES`: `data = data[12:]`, then
  image-type sniff on the payload; unrecognised payload is not an image.
- calibre `src/calibre/ebooks/mobi/reader/containers.py`
  `Container.load_image`: `data = data[12:]`, then `find_imgtype(data)`.
- xo/ivy `mobi/resource.go`: `cresHeader = 12`; `resourceType` recurses at
  `head[cresHeader:]`, `resource()` returns `buf[cresHeader:]`.
- Header bytes 4-12 are `0000 000C` in observed files (kovidgoyal,
  MobileRead KindleUnpack thread; kindling mobi.rs writes reserved `0u32` +
  offset `12u32`). Adobe/KDP publishing guidelines do not document CRES; the
  format readers above are the evidence.

Hypothesis check (presence vs whitelist): in kindlegen-produced single files
the HD copies live in a trailing CONT container (BOUNDARY, CONT, one
CRES/placeholder slot per LD image, kindle:embed list, CONTBOUNDARY, EOF —
kindling mobi.rs `HdContainer`; calibre mobi8 `extract_resources` CONT/CRES
branch), keyed by slot order. xo/ivy resolves CRES at the resource slot
itself. This fix covers the diagnosed gate: a CRES record reached through
the existing embed-slot mapping. Trailing CONT-container HD-overwrite
resolution (KindleUnpack `-i` semantics) is out of scope, see risks.

Returning the raw record would also be wrong even with a wider gate —
downstream decoding would see `CRES....` bytes — so the fix unwraps.

## Fix (minimal gate fix)

- `PalmDatabase.picture(int)`: also accepts `CRES` + image magic at
  `CRES_HEADER` (12). The offset-0 whitelist is unchanged, factored into
  `magic(index, offset)`; `startsWith(index, magic, offset)` added.
- `PalmDatabase.image(int)`: pictured record bytes, or null when not a
  picture; strips the 12-byte CRES header when present.
- `Kf8Book` asset callback and `MobiBook` asset callback now return
  `pdb.image(record)` instead of gating on `picture()` + raw `record()`.
  Cover checks and `Kf8Book.resources()` keep using `picture()`, so a CRES
  first resource / cover now passes those probes too, and cover bytes flow
  through the same unwrapping asset callback.

## Tests (synth fixture, discriminating)

`EbookToPdfTest` KF8 fixture parameterised with the second resource record
(`kf8Cres`, `cres()` helper writing the 12-byte header):

- `kf8CresHdImageReachesOutput`: CRES-wrapped PNG at the `kindle:embed:0002`
  slot. Asserts the asset bytes equal the unwrapped HD PNG and the converted
  PDF contains the image (`List.of(1, 0)`).
- `kf8CresNonImageStaysDropped`: CRES wrapping non-image bytes stays dropped
  (asset null) — CRES presence alone does not pass the gate.
- Existing `azw3ReadsSkeletonsFragmentsFlowsAndPictures` and
  `jointMobiReadsItsKf8Part` cover plain (non-CRES) KF8 images.

Red (pre-fix): `kf8CresHdImageReachesOutput` FAILED — actual array was null
(asset dropped); negative passed. Exit 1, 2 tests completed, 1 failed.
Green (post-fix): targeted 4 tests BUILD SUCCESSFUL (29s); full
`EbookToPdfTest` 44 tests, 0 failures (4m 46s); `Azw3RoundTripTest` BUILD
SUCCESSFUL. Single Gradle invocation per run, headless test JVMs only.

Logs (server-restart safe copies under the opencode temp dir):
ef18-red.log, ef18-green.log, ef18-class.log, ef18-azw3.log.

## Remaining risks

- Trailing CONT-container CRES slots (kindlegen HD container appended after
  the KF8 section) are not resolved to embed slots; only CRES at the
  embed-mapped record is unwrapped. Books whose only image copy is a plain
  LD record plus a CONT HD copy still render the LD copy.
- CRES payloads in formats outside the existing whitelist (e.g. WebP,
  JPEG-XR) still fail the gate, same as plain records today; nested CRES
  is unwrapped once, matching KindleUnpack/calibre.

## Changed files

- topdf/src/main/java/stirling/software/officeconvert/topdf/PalmDatabase.java
- topdf/src/main/java/stirling/software/officeconvert/topdf/Kf8Book.java
- topdf/src/main/java/stirling/software/officeconvert/topdf/MobiBook.java
- topdf/src/test/java/stirling/software/officeconvert/topdf/EbookToPdfTest.java
- subagents/ef18-cres/REPORT.md (this file)
