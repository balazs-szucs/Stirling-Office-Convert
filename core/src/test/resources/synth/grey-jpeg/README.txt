FD367 grey-JPEG fixture trio
=============================

input.pdf   One page: heading "Chapter Grey Jpeg", caption
            "MARKER-GREYJPEG DeviceGray JPEG 4500x3375 drawn 540pt",
            and a 4500x3375 single-component (DeviceGray) JPEG photo
            drawn at 540x405 pt (about 600 dpi effective).
            Synthetic: smooth grey gradient in 8px blocks with noise,
            generated for this fixture (Python/Pillow + PyMuPDF);
            no third-party book content.

output.epub Reference EPUB produced by the fixed build
            (PdfToEpub, Pictures.COMPACT). Its first inline picture
            (OEBPS/images/p1.jpg) is the source photo downsampled by
            MediaEncoder subsampling and re-encoded at quality 0.9.
            Before the fix the same picture was a 3-component RGB JPEG
            (greyscale content, colour encoding); after the fix it is
            a single-component JPEG. The byte saving is small (Java's
            JPEG writer subsamples chroma 4:2:0 by default, so the
            redundant channels cost little); the point is that a
            DeviceGray source stays greyscale.

The test (MediaEncoderJpegTest.aGreyJpegInAPdfStaysSingleComponentInTheEpub)
converts input.pdf itself and asserts those properties on its own
output; output.epub here is retained as the human-inspectable
reference, not byte-compared (EPUB metadata timestamps vary).
