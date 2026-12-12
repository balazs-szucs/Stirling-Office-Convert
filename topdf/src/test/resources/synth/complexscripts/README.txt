Input (bidi-override.html) shows bdo and unicode-bidi spans around Latin and Hebrew text.
Fixed output orders the wrapped runs as a browser does, including reversed ABC 123 in RTL.
Plain, embed, isolate and plaintext lines also keep their intended order.
Before the fix the bdo and unicode-bidi spans were not reversed.
