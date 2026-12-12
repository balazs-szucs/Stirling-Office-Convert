Parse-heavy form XObject: 20000 fill ops in one Form XObject, placed 30x on the page.

Before the fix, PDFBox re-inflated and re-lexed the form on every placement
(pptx ~6.4s CPU). FormTokens records the tokens once and replays them
(pptx ~3.8s CPU, -40%); output is unchanged (byte-identical except docProps timestamps).
