package ru.nukedo.cards;

import org.junit.Test;
import static org.junit.Assert.assertTrue;

public class CameraLensTest {
    @Test public void defaultRearLensCanFocusEvenWhenTheFirstCameraIsFixed() {
        int fixedLogical = CameraLens.preference(true, false, false, true, false, 26);
        int focusingPhysical = CameraLens.preference(true, false, true, false, true, 26);
        int front = CameraLens.preference(false, true, true, false, false, 26);
        assertTrue(focusingPhysical < fixedLogical);
        assertTrue(fixedLogical < front);
    }

    @Test public void automaticGroupAndNormalRearFieldOfViewTakePriority() {
        int automatic = CameraLens.preference(true, false, true, true, false, 0);
        int normal = CameraLens.preference(true, false, true, false, false, 28);
        int ultraWide = CameraLens.preference(true, false, true, false, false, 13);
        int tele = CameraLens.preference(true, false, true, false, false, 85);
        assertTrue(automatic < normal);
        assertTrue(normal < ultraWide);
        assertTrue(normal < tele);
    }
}
