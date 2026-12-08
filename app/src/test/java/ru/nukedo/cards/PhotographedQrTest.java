package ru.nukedo.cards;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.Result;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.PerspectiveTransform;
import com.google.zxing.qrcode.QRCodeWriter;
import java.util.Collections;
import org.junit.Test;
import static org.junit.Assert.*;

public class PhotographedQrTest {
    private static final int WIDTH = 600, HEIGHT = 380;
    private static final String CLUB_CODE = "A0000001234567813";

    @Test public void decodesSmallPerspectiveQrAtEitherAngleAndKeepsItsPrefix() throws Exception {
        BitMatrix symbol = new QRCodeWriter().encode(CLUB_CODE, BarcodeFormat.QR_CODE, 1, 1,
                Collections.singletonMap(EncodeHintType.MARGIN, 0));
        assertEquals(21, symbol.getWidth());
        for (int tilt : new int[]{-2, 2}) {
            byte[] frame = photograph(symbol, tilt);
            assertNull(new PreviewDecoder(false).decode(frame, WIDTH, HEIGHT));
            Result result = BackRecognition.readBarcode(frame, WIDTH, HEIGHT);
            assertNotNull(result);
            assertEquals(BarcodeFormat.QR_CODE, result.getBarcodeFormat());
            assertEquals(CLUB_CODE, result.getText());
            assertTrue(PreviewDecoder.canStore(result));
        }
    }

    // Sample a real encoded version-1 symbol through a camera homography, off centre on a coloured card.
    private static byte[] photograph(BitMatrix symbol, float perspective) {
        int size = symbol.getWidth();
        float anchor = 3.5f, far = size - anchor, span = size - 7;
        float x = 365, y = 230, ux = 5, uy = .5f, vx = -1.3f, vy = 4.8f;
        PerspectiveTransform toSymbol = PerspectiveTransform.quadrilateralToQuadrilateral(
                x, y, x + span*ux, y + span*uy,
                x + (span+perspective)*ux + span*vx, y + (span+perspective)*uy + span*vy,
                x + span*vx, y + span*vy, anchor, anchor, far, anchor, far, far, anchor, far);
        byte[] image = new byte[WIDTH * HEIGHT];
        float[] row = new float[WIDTH * 2];
        for (int j = 0; j < HEIGHT; j++) {
            for (int i = 0; i < WIDTH; i++) {
                row[i*2] = i + .5f;
                row[i*2+1] = j + .5f;
            }
            toSymbol.transformPoints(row);
            for (int i = 0; i < WIDTH; i++) {
                int col = (int)Math.floor(row[i*2]), line = (int)Math.floor(row[i*2+1]);
                boolean onPaper = col >= -4 && line >= -4 && col < size+4 && line < size+4;
                boolean black = col >= 0 && line >= 0 && col < size && line < size && symbol.get(col, line);
                image[j*WIDTH+i] = (byte)(black ? 40 : onPaper ? 240 : 170);
            }
        }
        return image;
    }
}
