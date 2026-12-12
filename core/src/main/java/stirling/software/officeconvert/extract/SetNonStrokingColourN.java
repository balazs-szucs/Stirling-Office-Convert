package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.util.List;

import org.apache.pdfbox.contentstream.PDFStreamEngine;
import org.apache.pdfbox.contentstream.operator.MissingOperandException;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingColorN;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;

public final class SetNonStrokingColourN extends SetNonStrokingColorN {

    public SetNonStrokingColourN(PDFStreamEngine context) {
        super(context);
    }

    @Override
    public void process(Operator operator, List<COSBase> arguments) throws IOException {
        try {
            super.process(operator, arguments);
        } catch (MissingOperandException e) {
            PDColor colour = PdfColours.fallbackColour(getColorSpace(), arguments);
            if (colour == null) {
                throw e;
            }
            setColor(colour);
        }
    }
}
