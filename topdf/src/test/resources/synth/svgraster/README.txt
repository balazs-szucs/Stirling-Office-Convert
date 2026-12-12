SVG image with no viewBox, width and height 100.
The red rect inside is 100% by 100%, so it fills the 200px box.
Before the fix, 100% was read as 1 unit and almost nothing was drawn.
output.pdf is the converter output for img-novb-rectpct.html.
