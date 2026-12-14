package ru.nukedo.cards;

import android.graphics.Path;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.Arrays;

/** Portable path commands for the private cover cache, in source pixel coordinates. */
final class VectorPath {
    private static final int MOVE=0, LINE=1, CUBIC=2, CLOSE=3;
    private static final int[] ARITY={2,2,6,0};
    private float[] data = new float[64];
    private int size;

    int size() { return size; }
    float command(int index) { return data[index]; }

    private void add(double number) {
        if (size==data.length) data=Arrays.copyOf(data,size*2);
        data[size++]=(float)number;
    }
    void move(double x,double y) { add(MOVE); add(x); add(y); }
    void line(double x,double y) { add(LINE); add(x); add(y); }
    void cubic(double a,double b,double c,double d,double x,double y) {
        add(CUBIC); add(a); add(b); add(c); add(d); add(x); add(y);
    }
    void close() { add(CLOSE); }

    Path build() {
        Path p=new Path();
        p.setFillType(Path.FillType.EVEN_ODD);
        for (int i=0;i<size;) {
            int verb=(int)data[i++];
            switch (verb) {
                case MOVE: p.moveTo(data[i],data[i+1]); break;
                case LINE: p.lineTo(data[i],data[i+1]); break;
                case CUBIC: p.cubicTo(data[i],data[i+1],data[i+2],data[i+3],data[i+4],data[i+5]); break;
                case CLOSE: p.close(); break;
            }
            i+=ARITY[verb];
        }
        return p;
    }

    void writeTo(DataOutput out) throws IOException {
        out.writeInt(size);
        for (int i=0;i<size;i++) out.writeFloat(data[i]);
    }

    static VectorPath readFrom(DataInput in,int budget) throws IOException {
        int count=in.readInt();
        if (count<1 || count>budget) throw new IOException("Invalid path length");
        VectorPath path=new VectorPath();
        path.data=new float[count];
        boolean open=false;
        while (path.size<count) {
            float value=in.readFloat();
            int verb=(int)value;
            if (value!=verb || verb<0 || verb>=ARITY.length || (verb==MOVE)==open
                    || path.size+ARITY[verb]>=count) throw new IOException("Invalid path command");
            open=verb!=CLOSE;
            path.add(verb);
            for (int i=0;i<ARITY[verb];i++) {
                float coord=in.readFloat();
                if (!(Math.abs(coord)<=4096)) throw new IOException("Invalid coordinate");
                path.add(coord);
            }
        }
        if (open) throw new IOException("Incomplete path");
        return path;
    }
}
