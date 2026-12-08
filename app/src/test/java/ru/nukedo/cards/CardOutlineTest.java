package ru.nukedo.cards;

import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.*;

public class CardOutlineTest {
    @Test public void skewedCardIsLocatedIncludingAllFourCorners() {
        int w=200,h=150;
        int[][] quad={{31,28},{179,40},{163,117},{20,108}};
        int[] pixels=new int[w*h];
        for(int y=0;y<h;y++) for(int x=0;x<w;x++) {
            boolean inside=true;
            for(int i=0;i<4;i++) {
                int[] a=quad[i],b=quad[(i+1)%4];
                if((b[0]-a[0])*(y-a[1]) < (b[1]-a[1])*(x-a[0])) inside=false;
            }
            int noise=(x*53+y*17)%11;
            int base=inside ? 0xffbaa433 : 0xff312f29;
            if(inside && y>60 && y<96 && x>60 && x<122 && x%5<3) base=0xff25201b;
            pixels[y*w+x]=base+noise;
        }
        float[] q=CardOutline.gallery(pixels,w,h);
        assertTrue(CardOutline.valid(q));
        for(int i=0;i<4;i++) {
            assertEquals(quad[i][0],q[i*2]*(w-1),3);
            assertEquals(quad[i][1],q[i*2+1]*(h-1),3);
        }
    }

    @Test public void missingOutlinePreservesFullPhotoInsteadOfCroppingRandomly() {
        int[] uniform=new int[150*95];
        Arrays.fill(uniform,0xffdddddd);
        assertArrayEquals(CardOutline.whole(),CardOutline.detect(uniform,150,95),0);
    }

    @Test public void galleryKeepsPrintedNumberBesideContrastingQrLabelOnCroppedCard() {
        int w=220, h=139;
        int[] pixels=new int[w*h];
        Arrays.fill(pixels,0xffffb542);
        for (int y=32; y<=106; y++) for (int x=129; x<=203; x++) {
            boolean ink=x>=135 && x<198 && y>=38 && y<101 && ((x-135)/3+((y-38)/3)*3)%7<3;
            pixels[y*w+x]=ink ? 0xff191817 : 0xffffffff;
        }
        for (int y=65; y<75; y++) for (int x=14; x<111; x++)
            if (x%5<2) pixels[y*w+x]=0xff292722;
        float[] rectangle = CardOutline.detect(pixels,w,h);
        assertTrue("Fixture must have a detectable QR backing at right",rectangle[0]>.55f);
        assertArrayEquals(CardOutline.whole(),CardOutline.gallery(pixels,w,h),0);
    }

    @Test public void manualCornersAndAspectSurviveRotation() {
        float[] q={.1f,.2f,.9f,.22f,.88f,.76f,.09f,.78f};
        float[] rotated=CardOutline.rotateClockwise(q);
        assertTrue(CardOutline.valid(rotated));
        assertEquals(.22f,rotated[0],.0001f);
        assertEquals(.09f,rotated[1],.0001f);
        int[] portrait=CardOutline.outputSize(rotated,1200,1600,1600);
        int[] landscape=CardOutline.outputSize(q,1600,1200,1600);
        assertEquals(landscape[0],portrait[1]);
        assertEquals(landscape[1],portrait[0]);
        for(int i=0;i<3;i++) rotated=CardOutline.rotateClockwise(rotated);
        assertArrayEquals(q,rotated,.0001f);
        assertFalse(CardOutline.valid(new float[]{0,0,1,1,1,0,0,1}));
        assertArrayEquals(new int[]{1600,1009},CardOutline.outputSize(CardOutline.whole(),3424,2160,1600));
    }
}
