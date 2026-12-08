package ru.nukedo.cards;

import java.util.Arrays;

/** Four ordered corners in normalized image coordinates: TL, TR, BR, BL. */
final class CardOutline {
    private CardOutline() {}

    static float[] whole() { return new float[]{0,0, 1,0, 1,1, 0,1}; }

    static boolean valid(float[] q) {
        if (q == null || q.length != 8) return false;
        double twiceArea = 0;
        for (int i = 0; i < 4; i++) {
            int a = 2*i, b = 2*((i+1)%4), c = 2*((i+2)%4);
            if (!(q[a] >= 0 && q[a] <= 1 && q[a+1] >= 0 && q[a+1] <= 1)) return false;
            float dx = q[b]-q[a], dy = q[b+1]-q[a+1];
            if (dx*(q[c+1]-q[b+1]) - dy*(q[c]-q[b]) < .001f) return false;
            twiceArea += q[a]*q[b+1]-q[b]*q[a+1];
        }
        return twiceArea >= .025;
    }

    static float[] rotateClockwise(float[] q) {
        float[] rotated = new float[8];
        for (int i=0; i<4; i++) {
            int dest = (i+1)%4*2;
            rotated[dest] = 1-q[i*2+1];
            rotated[dest+1] = q[i*2];
        }
        return rotated;
    }

    static int[] outputSize(float[] q, int w, int h, int maxEdge) {
        double horizontal = Math.max(length(q,0,1,w,h), length(q,3,2,w,h));
        double vertical = Math.max(length(q,0,3,w,h), length(q,1,2,w,h));
        double ratio = horizontal / vertical;
        // Most loyalty cards have the ID-1 proportions. Allow square and unusually long cards too.
        if (ratio > 1.30 && ratio < 1.92) ratio = 85.60/53.98;
        else if (1/ratio > 1.30 && 1/ratio < 1.92) ratio = 53.98/85.60;
        double edge = Math.min(maxEdge, Math.max(horizontal,vertical));
        return new int[]{Math.max(1,(int)Math.round(edge*Math.min(1,ratio))),
                Math.max(1,(int)Math.round(edge*Math.min(1,1/ratio)))};
    }

    private static double length(float[] q,int a,int b,int w,int h) {
        return Math.hypot((q[2*a]-q[2*b])*w,(q[2*a+1]-q[2*b+1])*h);
    }

    static float[] gallery(int[] pixels, int w, int h) {
        float[] q = detect(pixels,w,h);
        // A ready-to-use card often has no outside edges at all. A contrasting inset
        // (QR label, barcode backing, logo) can then be the only four-sided object.
        // Keep the entire side when an aligned insert covers only part of a card-shaped photo.
        double ratio = (double)Math.max(w,h)/Math.min(w,h);
        if (Math.abs(Math.log(ratio / (85.60/53.98))) > .075) return q;
        float insetWidth = Math.max(q[2],q[4])-Math.min(q[0],q[6]);
        float insetHeight = Math.max(q[5],q[7])-Math.min(q[1],q[3]);
        boolean level = Math.max(Math.abs(q[1]-q[3]),Math.abs(q[7]-q[5])) < .045
                && Math.max(Math.abs(q[0]-q[6]),Math.abs(q[2]-q[4])) < .045;
        if (level && (insetWidth < .63 || insetHeight < .63)) return whole();
        return q;
    }

    /** Segment a thumbnail at several color thresholds. Only accept shapes backed by four visible edges. */
    static float[] detect(int[] pixels, int w, int h) {
        if (w < 16 || h < 16 || pixels.length != w*h) return whole();
        Search search = new Search(w,h,pixels);
        int[] values = new int[w*h];
        int[][] corners = {{1,1},{w-2,1},{1,h-2},{w-2,h-2}};
        for (int pass=0; pass<8; pass++) {
            int ref = pass < 4 ? 0 : pixels[corners[pass-4][1]*w+corners[pass-4][0]];
            for (int i=0; i<values.length; i++) {
                int p = pixels[i];
                if (pass == 0) values[i]=(((p>>16)&255)*77+((p>>8)&255)*150+(p&255)*29)>>8;
                else if (pass < 4) values[i]=(p>>((pass-1)*8))&255;
                else values[i]=difference(p,ref);
            }
            if (pass < 4) {
                for (int t=40; t<=220; t+=45) {
                    search.components(values,t,true);
                    search.components(values,t,false);
                }
            } else {
                search.components(values,28,true);
                search.components(values,65,true);
            }
        }
        return search.best;
    }

    private static int difference(int a,int b) {
        return Math.max(Math.abs((a&255)-(b&255)), Math.max(
                Math.abs(((a>>8)&255)-((b>>8)&255)),Math.abs(((a>>16)&255)-((b>>16)&255))));
    }

    private static final class Search {
        final int w,h;
        final int[] pixels,queue,boundary;
        final boolean[] seen;
        float[] best = whole();
        double score = .22;
        Search(int w,int h,int[] pixels) {
            this.w=w; this.h=h; this.pixels=pixels;
            queue=new int[pixels.length]; boundary=new int[pixels.length]; seen=new boolean[pixels.length];
        }
        void components(int[] values,int threshold,boolean above) {
            Arrays.fill(seen,false);
            for(int start=0;start<values.length;start++) {
                if(seen[start] || (values[start]>=threshold)!=above) continue;
                int count=1, edges=0;
                queue[0]=start; seen[start]=true;
                for(int at=0;at<count;at++) {
                    int p=queue[at], x=p%w, y=p/w;
                    boolean edge=false;
                    for(int side=0;side<4;side++) {
                        if ((side==0 && x==0)||(side==1 && x==w-1)||
                                (side==2 && y==0)||(side==3 && y==h-1)) { edge=true; continue; }
                        int n=side==0?p-1:side==1?p+1:side==2?p-w:p+w;
                        if ((values[n]>=threshold)!=above) edge=true;
                        else if(!seen[n]) { seen[n]=true; queue[count++]=n; }
                    }
                    if(edge) boundary[edges++]=x*h+y;
                }
                if(count>=values.length*.09 && edges>=8) candidate(count,edges);
            }
        }
        long cross(int a,int b,int c) {
            return (long)(b/h-a/h)*(c%h-a%h)-(long)(b%h-a%h)*(c/h-a/h);
        }
        void candidate(int count,int edges) {
            Arrays.sort(boundary,0,edges);
            int[] hull=new int[edges+1];
            int n=0;
            for(int i=0;i<edges;i++) {
                while(n>=2 && cross(hull[n-2],hull[n-1],boundary[i])<=0) n--;
                hull[n++]=boundary[i];
            }
            int split=n;
            for(int i=edges-2;i>=0;i--) {
                while(n>split && cross(hull[n-2],hull[n-1],boundary[i])<=0) n--;
                hull[n++]=boundary[i];
            }
            if(--n<4) return;
            while(n>4) {
                int remove=0;
                long smallest=Long.MAX_VALUE;
                for(int i=0;i<n;i++) {
                    long area=cross(hull[(i+n-1)%n],hull[i],hull[(i+1)%n]);
                    if(area<smallest) { smallest=area; remove=i; }
                }
                System.arraycopy(hull,remove+1,hull,remove,n-remove-1); n--;
            }
            int first=0;
            for(int i=1;i<4;i++) if(hull[i]/h+hull[i]%h < hull[first]/h+hull[first]%h) first=i;
            float[] q=new float[8];
            for(int i=0;i<4;i++) {
                int p=hull[(first+i)%4];
                q[i*2]=(float)(p/h)/(w-1);
                q[i*2+1]=(float)(p%h)/(h-1);
            }
            if(!valid(q)) return;
            double area=(cross(hull[0],hull[1],hull[2])+cross(hull[0],hull[2],hull[3]))*.5/(w*h);
            if(area<.09 || count/(area*w*h)<.58 || area>.97) return;
            double product=1;
            for(int i=0;i<4;i++) {
                int a=hull[i],b=hull[(i+1)%4];
                int dx=b/h-a/h,dy=b%h-a%h;
                double len=Math.hypot(dx,dy);
                if(len<Math.min(w,h)*.13) return;
                double ox=-dy/len*2.7, oy=dx/len*2.7;
                int hits=0;
                for(int k=1;k<=15;k++) {
                    double x=a/h+dx*k/16.0, y=a%h+dy*k/16.0;
                    int x1=(int)Math.round(x+ox), y1=(int)Math.round(y+oy);
                    int x2=(int)Math.round(x-ox), y2=(int)Math.round(y-oy);
                    if(x1<0||x2<0||x1>=w||x2>=w||y1<0||y2<0||y1>=h||y2>=h) continue;
                    if(difference(pixels[y1*w+x1],pixels[y2*w+x2])>23) hits++;
                }
                if(hits<5) return;
                product*=hits/15.0;
            }
            double confidence=Math.pow(product,.25)*Math.sqrt(area);
            if(confidence>score) { score=confidence; best=q; }
        }
    }
}
