package ru.nukedo.cards;

import org.junit.Test;
import java.util.ArrayList;
import java.io.*;
import java.util.Arrays;

import static org.junit.Assert.*;

public class ContourFitTest {
    private static final int PAPER=0xffeeeeee, INK=0xff112244;

    private VectorPath trace(int[] mask,int w,int h) {
        ContourFit fit=new ContourFit(mask,mask,w,h);
        VectorPath out=new VectorPath();
        InkContours.draw(mask,w,h,PAPER,new InkContours.Painter() {
            public void begin(int color) {}
            public void loop(int[] v,int n,int stride) { fit.trace(out,v,n,stride); }
            public void fill() {}
        });
        return out;
    }

    // Evaluate the stored geometry independently from the Android renderer.
    private static class Outline {
        final ArrayList<double[]> edges=new ArrayList<>();
        double x,y,x0,y0;
        int curves;
        void moveTo(double u,double v) { x=x0=u; y=y0=v; }
        void lineTo(double u,double v) { edges.add(new double[]{x,y,u,v}); x=u; y=v; }
        void closePath() { lineTo(x0,y0); }
        void curveTo(double a,double b,double c,double d,double u,double v) {
            double startX=x,startY=y;
            curves++;
            for (int j=1;j<=32;j++) {
                double t=j/32.0,s=1-t;
                lineTo(s*s*s*startX+3*s*s*t*a+3*s*t*t*c+t*t*t*u,
                        s*s*s*startY+3*s*s*t*b+3*s*t*t*d+t*t*t*v);
            }
        }
        boolean contains(double u,double v) {
            boolean inside=false;
            for (double[] e:edges) if ((e[1]>v)!=(e[3]>v) &&
                    u<e[0]+(v-e[1])*(e[2]-e[0])/(e[3]-e[1])) inside=!inside;
            return inside;
        }
    }

    private Outline replay(VectorPath path) {
        Outline shape=new Outline();
        for (int i=0;i<path.size();) {
            switch ((int)path.command(i++)) {
                case 0: shape.moveTo(path.command(i++),path.command(i++)); break;
                case 1: shape.lineTo(path.command(i++),path.command(i++)); break;
                case 2: shape.curveTo(path.command(i++),path.command(i++),path.command(i++),
                        path.command(i++),path.command(i++),path.command(i++)); break;
                case 3: shape.closePath(); break;
                default: fail("Unexpected command");
            }
        }
        return shape;
    }

    @Test public void brokenRingFitsTwoSmoothArcsEvenAtACardEdge() {
        int w=240,h=170;
        int[] pixels=new int[w*h];
        for (int y=0;y<h;y++) for (int x=0;x<w;x++) {
            double d=Math.hypot(x+.5-210,y+.5-136);
            pixels[y*w+x]=d<117 && d>78 ? INK : PAPER;
        }
        Outline result=replay(trace(pixels,w,h));
        int curves=result.curves;
        assertTrue("A circular edge should need only a few smooth arcs, got "+curves,curves>=2 && curves<=12);
        for (int angle=186;angle<268;angle++) {
            double rad=Math.toRadians(angle);
            for (double r : new double[]{77,79,116,118})
                assertEquals(r>78 && r<117,result.contains(210+r*Math.cos(rad),136+r*Math.sin(rad)));
        }
    }

    @Test public void triangleHasStraightSidesAndSharpPoint() {
        int w=300,h=214;
        int[] pixels=new int[w*h];
        for (int y=0;y<h;y++) for (int x=0;x<w;x++)
            pixels[y*w+x]=Math.abs(x-150)<(y-14)*.54 ? INK : PAPER;
        Outline path=replay(trace(pixels,w,h));
        assertTrue(path.contains(150,17));
        for (int y=21;y<h-1;y++) for (int sign:new int[]{-1,1}) {
            double edge=150.5+sign*(y-14)*.54;
            assertTrue(path.contains(edge-sign*1.5,y+.5));
            assertFalse(path.contains(edge+sign*1.5,y+.5));
        }
    }

    @Test public void hairlineAndBothLetterCountersSurvivePersistence() throws IOException {
        int w=80,h=50;
        int[] pixels=new int[w*h];
        Arrays.fill(pixels,PAPER);
        for (int y=4;y<44;y++) for (int x=4;x<27;x++)
            if (x<8 || x>22 || y<8 || y>=40 || y>=21 && y<26) pixels[y*w+x]=INK;
        for (int x=30;x<70;x++) pixels[24*w+x]=INK;
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        trace(pixels,w,h).writeTo(new DataOutputStream(bytes));
        VectorPath copy=VectorPath.readFrom(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())),2000);
        Outline result=replay(copy);
        assertFalse(result.contains(17,12));
        assertFalse(result.contains(17,34));
        assertTrue(result.contains(17,23));
        assertTrue(result.contains(32,24.5));
        assertFalse(result.contains(32,23.5));
    }

    @Test public void smallDistinctPrintedAccentIsNotDiscarded() {
        int[] photo=new int[128*80];
        Arrays.fill(photo,0xff1c1c1c);
        for (int y=20;y<36;y++) Arrays.fill(photo,y*128+60,y*128+76,0xff3c1c1c);
        FlatArtwork.repaint(photo,128,80);
        assertNotEquals(photo[0],photo[25*128+68]);
    }

    @Test public void softTransitionDoesNotFuseInksWithDifferentHues() {
        int w=200,h=100;
        int[] photo=new int[w*h];
        for (int y=0;y<h;y++) for (int x=0;x<w;x++) {
            int level=Math.max(0,Math.min(16,x-90));
            photo[y*w+x]=0xffee0000 | (180+level*3)<<8 | (186-level*7);
        }
        FlatArtwork.repaint(photo,w,h);
        int rose=photo[50*w+50], gold=photo[50*w+150];
        assertTrue("The blue channel separates rose from gold",(rose&255)>(gold&255)+80);
    }

    @Test public void closedRingAndSquareDotKeepTheirDistinctGeometry() {
        int w=170,h=134;
        int[] pixels=new int[w*h];
        for (int y=0;y<h;y++) for (int x=0;x<w;x++) {
            double r=Math.hypot(x+.5-70,y+.5-65);
            pixels[y*w+x]=r<60 && r>37 || x>=145 && x<157 && y>=23 && y<35 ? INK : PAPER;
        }
        Outline result=replay(trace(pixels,w,h));
        assertTrue(result.contains(145.5,23.5));
        assertFalse(result.contains(70,65));
        for (int i=0;i<360;i+=3) {
            double a=Math.toRadians(i);
            for (double r:new double[]{36.5,37.5,59.5,60.5})
                assertEquals(r>37 && r<60,result.contains(70+r*Math.cos(a),65+r*Math.sin(a)));
        }
    }

    @Test public void invalidCacheLengthsAndNonFiniteCoordinatesAreRejected() throws IOException {
        for (int count:new int[]{Integer.MAX_VALUE,4}) {
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            DataOutputStream stream=new DataOutputStream(bytes);
            stream.writeInt(count);
            stream.writeFloat(0);stream.writeFloat(Float.NaN);stream.writeFloat(1);stream.writeFloat(3);
            DataInput in=new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
            assertThrows(IOException.class,()->VectorPath.readFrom(in,100));
        }
    }
}
