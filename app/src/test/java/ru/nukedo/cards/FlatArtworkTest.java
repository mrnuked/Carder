package ru.nukedo.cards;

import org.junit.Test;
import java.util.HashSet;
import java.util.Set;
import static org.junit.Assert.*;

public class FlatArtworkTest {
    @Test public void angledGlareDoesNotSplitTheLogoOfAnUnknownMerchant() {
        int w=360, h=220;
        int[] pixels = new int[w*h];
        java.util.Random noise = new java.util.Random(106);
        for (int y=0;y<h;y++) for (int x=0;x<w;x++) {
            double radius = Math.hypot(x-243,y-94);
            int ink = radius>35 && radius<80 ? 0x24cab4 : 0x0a3649;
            double t = (x+y*.4-290)/38;
            int light = (int)Math.round(34*Math.exp(-t*t))+noise.nextInt(5);
            pixels[y*w+x]=0xff000000|(ink+light*0x010101);
        }
        int base = FlatArtwork.repaint(pixels,w,h);
        assertEquals(pixels[20], base);
        assertEquals(base, pixels[94*w+243]);
        assertNotEquals(base, pixels[94*w+295]);
        assertEquals(pixels[94*w+295],pixels[94*w+188]);
        int[] rings = {0};
        InkContours.draw(pixels,w,h,base,new InkContours.Painter() {
            public void begin(int color) { assertNotEquals(base,color); }
            public void loop(int[] points,int count,int stride) { if (count>=3) rings[0]++; }
            public void fill() {}
        });
        assertEquals("The ring has an outer and an inner path",2,rings[0]);
    }

    @Test public void sharedShadowFlattensWithoutErasingThinType() {
        int width=240, height=144;
        int[] pixels=new int[width*height];
        for (int y=0;y<height;y++) {
            for (int x=0;x<width;x++) {
                boolean lettering=(y%24==7 || x%24==4) && y<74;
                int ink=lettering ? 0xf0f0e2 : 0x185147;
                double exposure=.55+.45*x/(width-1);
                pixels[y*width+x]=0xff000000 | lit(ink>>16,exposure)<<16
                        | lit(ink>>8,exposure)<<8 | lit(ink,exposure);
            }
        }
        int left=height/2*width+20, right=height/2*width+width-21;
        int originalRange=green(pixels[right])-green(pixels[left]);
        FlatArtwork.repaint(pixels,width,height);
        assertTrue(originalRange>24);
        assertTrue(Math.abs(green(pixels[right])-green(pixels[left])) < originalRange*.35);
        // A single-pixel vertical stroke and its two flanking background pixels.
        int stroke=20*width+28;
        assertTrue(green(pixels[stroke])>green(pixels[stroke-1])+75);
        assertTrue(green(pixels[stroke])>green(pixels[stroke+1])+75);
    }

    @Test public void continuousGradientKeepsTonality() {
        int width=256, height=90;
        int[] pixels=new int[width*height];
        for (int y=0;y<height;y++) for (int x=0;x<width;x++) {
            int tone=24+x*200/255;
            pixels[y*width+x]=0xff000000 | tone<<16 | tone<<8 | tone;
        }
        FlatArtwork.repaint(pixels,width,height);
        Set<Integer> tones=new HashSet<>();
        for (int x=0;x<width;x++) tones.add(green(pixels[width*40+x]));
        assertTrue("Continuous shading should survive palette selection",tones.size()>100);
    }

    @Test public void texturedPhotoIsRedrawnInSolidInksEvenWithoutAMatchingEdition() {
        int w=192, h=120;
        int[] pixels=new int[w*h];
        java.util.Random noise=new java.util.Random(51);
        for (int y=0;y<h;y++) for (int x=0;x<w;x++) {
            int grain=noise.nextInt(16);
            int r=35+grain+x/2, g=64+grain+y/2, b=160+grain-x/3;
            pixels[y*w+x]=0xff000000|r<<16|g<<8|b;
            if (x==49 && y>25 && y<90) pixels[y*w+x]=0xffeee7d7;
        }
        FlatArtwork.repaint(pixels,w,h);
        Set<Integer> inks=new HashSet<>();
        for (int c:pixels) inks.add(c);
        assertTrue(inks.size()<=16);
        assertTrue(green(pixels[60*w+49])-green(pixels[60*w+48])>80);
    }

    @Test public void merchantColoredPaperAloneDoesNotMatchAClubEdition() {
        int w=96,h=60;
        int[] pixels=new int[w*h];
        java.util.Arrays.fill(pixels,0xffba3024);
        for (int y=8;y<49;y++) for (int x=43;x<88;x++) pixels[y*w+x]=0xffefece5;
        assertEquals(0,ClubArtwork.identify(false,pixels,w,h));
        java.util.Arrays.fill(pixels,0xff19568c);
        for (int y=26;y<32;y++) for (int x=10;x<82;x++) pixels[y*w+x]=0xffeeeedd;
        assertEquals(0,ClubArtwork.identify(true,pixels,w,h));
    }

    @Test public void vectorPathsPreserveHolesAndSeparateDiagonallyTouchingShapes() {
        int w=11,h=11,ink=0xff552277;
        int[] pixels=new int[w*h];
        java.util.Arrays.fill(pixels,0xffeeeeee);
        for (int y=1;y<7;y++) for (int x=1;x<7;x++)
            if (x==1 || y==1 || x==6 || y==6) pixels[y*w+x]=ink;
        pixels[7*w+7]=ink;
        int[] contours={0}, insideArea={0};
        InkContours.draw(pixels,w,h,new InkContours.Painter() {
            boolean selected;
            public void begin(int color) { selected=color==ink; }
            public void loop(int[] points,int count,int stride) {
                if (!selected) return;
                contours[0]++;
                for (int i=0;i<count;i++) {
                    int a=points[i], b=points[(i+1)%count];
                    insideArea[0]+=(a%stride)*(b/stride)-(b%stride)*(a/stride);
                }
            }
            public void fill() {}
        });
        assertEquals(3,contours[0]);
        assertEquals(2*(36-16+1),insideArea[0]);
    }

    private static int green(int c) { return c>>8 & 255; }
    private static int lit(int c,double exposure) { return (int)Math.round((c&255)*exposure); }
}
