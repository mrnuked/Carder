package ru.nukedo.cards;

import org.junit.Test;
import static org.junit.Assert.assertArrayEquals;

public class CardFramingTest {
    @Test public void wideJpegCropsTheTopAndBottomOfTheFourByThreePreview() {
        float[] q = CardFraming.inPicture(new float[]{100,75,300,225},
                400,300,800,600,1600,900,false,4/3f);
        assertArrayEquals(new float[]{.25f,1/6f,.75f,5/6f},q,.0001f);
    }
    @Test public void tallScreenCropsTheSidesOfTheCameraPreview() {
        float[] q = CardFraming.inPicture(new float[]{30,180,270,330},
                300,600,300,400,1200,1600,false);
        assertArrayEquals(new float[]{105/450f,.3f,345/450f,.55f},q,.0001f);
    }

    @Test public void squareScreenKeepsTheCentreOfAWideImage() {
        float[] q = CardFraming.inPicture(new float[]{40,100,360,300},
                400,400,800,600,2400,1800,false);
        assertArrayEquals(new float[]{.2f,.25f,.8f,.75f},q,.0001f);
    }

    @Test public void differentPreviewAndJpegAspectsAndMirroredPreview() {
        float[] q = CardFraming.inPicture(new float[]{16,0,96,90},
                160,90,1600,900,2400,1800,true);
        assertArrayEquals(new float[]{.4f,.125f,.9f,.875f},q,.0001f);
    }
}
