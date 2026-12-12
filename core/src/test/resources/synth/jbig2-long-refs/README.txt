A PDF page with a JBIG2 picture and a caption line under it.
The JBIG2 stream starts with a file header giving one page.
Its region segment uses the long form for its reference count.
The picture data after the headers is only a placeholder.
Converting to SVG reads those headers to size the bitmap, and the caption survives.
