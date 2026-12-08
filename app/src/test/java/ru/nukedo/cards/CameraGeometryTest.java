package ru.nukedo.cards;

import org.junit.Test;
import static org.junit.Assert.assertArrayEquals;

public class CameraGeometryTest {
    @Test public void softwareZoomMapsTheVisibleStencilToTheCentreOfTheOriginalJpeg() {
        float[] frame = CameraGeometry.beforeZoom(new float[]{30,180,270,330},300,600,2);
        float[] jpeg = CardFraming.inPicture(frame,300,600,300,400,1200,1600,false);
        assertArrayEquals(new float[]{.3666667f,.4f,.6333333f,.525f},jpeg,.0001f);
        assertArrayEquals(new float[]{.4f,.6333333f},CameraGeometry.sensorPoint(
                CameraGeometry.beforeZoom(.1f,1,2),CameraGeometry.beforeZoom(.3f,1,2),300,600,400,300,90,false),.0001f);
    }
    @Test public void tapInSquarePreviewAccountsForCroppingBeforeRotation() {
        // 4:3 landscape buffer rotated into portrait, top/bottom cropped equally for square view.
        assertArrayEquals(new float[]{.125f,1}, CameraGeometry.sensorPoint(0,0,400,400,800,600,90,false), .0001f);
        assertArrayEquals(new float[]{.875f,0}, CameraGeometry.sensorPoint(1,1,400,400,800,600,90,false), .0001f);
    }
    @Test public void frontPreviewMirroringIsReversedBeforeSensorRotation() {
        assertArrayEquals(new float[]{0,0}, CameraGeometry.sensorPoint(0,0,300,400,800,600,90,true), .0001f);
        assertArrayEquals(new float[]{1,1}, CameraGeometry.sensorPoint(0,0,300,400,800,600,270,true), .0001f);
        assertArrayEquals(new float[]{1,1}, CameraGeometry.sensorPoint(0,0,400,300,800,600,180,false), .0001f);
    }
}
