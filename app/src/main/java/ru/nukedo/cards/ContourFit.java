package ru.nukedo.cards;

/** Fit ink boundaries in photo coordinates. Points follow the same winding as the original ring. */
final class ContourFit {
    private final int[] photo, labels;
    private final int w, h;
    private int n;
    private double[] x, y;
    private boolean[] corner;
    private VectorPath path;
    private boolean fine;

    ContourFit(int[] photo, int[] labels, int w, int h) {
        this.photo=photo;
        this.labels=labels;
        this.w=w;
        this.h=h;
    }

    void trace(VectorPath out, int[] v, int count, int stride) {
        n=count;
        path=out;
        int left=w, top=h, right=0, bottom=0;
        for (int i=0;i<n;i++) {
            int u=v[i]%stride, t=v[i]/stride;
            left=Math.min(left,u); top=Math.min(top,t);
            right=Math.max(right,u); bottom=Math.max(bottom,t);
        }
        // Keep dots, counters and hairlines. Rounding them could erase a whole stroke.
        int thin=Math.min(right-left,bottom-top);
        if (thin<=2 || n<=10) {
            path.move(v[0]%stride,v[0]/stride);
            for (int i=1;i<n;i++) if (v[i]-v[i-1]!=v[(i+1)%n]-v[i])
                path.line(v[i]%stride,v[i]/stride);
            path.close();
            return;
        }

        // A short kernel and a tighter fit for small lettering than for large graphics.
        fine=Math.max(right-left,bottom-top)<=Math.max(32,Math.max(w,h)/9);
        double[] mx=new double[n], my=new double[n];
        for (int i=0;i<n;i++) {
            int u=v[i]%stride, t=v[i]/stride, next=v[(i+1)%n];
            int dx=next%stride-u, dy=next/stride-t;
            double shift=0;
            if (dx==0 && u>0 && u<w) shift=offset(Math.min(t,t+dy)*w+u,1,u,w);
            if (dy==0 && t>0 && t<h) shift=offset(t*w+Math.min(u,u+dx),w,t,h);
            mx[i]=u+dx*.5+(dx==0 ? shift : 0);
            my[i]=t+dy*.5+(dy==0 ? shift : 0);
        }

        x=new double[n]; y=new double[n]; corner=new boolean[n];
        double[] score=new double[n];
        int span=fine ? (thin<22 ? 2 : 3) : 4;
        for (int i=0;i<n;i++) {
            x[i]=mean(mx,i,span); y[i]=mean(my,i,span);
            double a=mean(mx,i,1), b=mean(my,i,1);
            score[i]=Math.min(turn(mx,my,i,a,b,3),turn(mx,my,i,a,b,fine ? 5 : 8));
        }
        // Test a complete round mark before corner detection so an isolated speck
        // or a contact with another ink cannot force corners onto a circle.
        if (thin>=8 && n<2*(right-left+bottom-top)+6) {
            double area=0;
            for (int i=0;i<n;i++) {
                int next=v[(i+1)%n];
                area+=(v[i]%stride)*(next/stride)-(next%stride)*(v[i]/stride);
            }
            double fill=Math.abs(area)/2/((right-left)*(bottom-top));
            if (fill>.68 && fill<.90 && (arc(0,n) || oval(left,top,right,bottom))) return;
        }
        int start=-1;
        for (int i=0;i<n;i++) {
            if (score[i]<.32 || score[i]<score[index(i-1)] || score[i]<=score[index(i+1)]
                    || score[i]<score[index(i-2)] || score[i]<=score[index(i+2)]) continue;
            if (fine && thin>22 && turn(mx,my,i,x[i],y[i],9)<.24) continue;
            x[i]=v[i]%stride; y[i]=v[i]/stride;
            corner[i]=true;
            start=i;
        }
        if (start<0) {
            start=0;
            for (int i=1;i<n;i++) if (x[i]<x[start]) start=i;
        } else if (fine) {
            // Snap the ends of nearly horizontal/vertical type strokes to their
            // measured centreline. Do not straighten intentional slanted strokes.
            int previous=start;
            for (int i=start+1;i<=start+n;i++) if (corner[index(i)]) {
                align(previous,i,x);
                align(previous,i,y);
                previous=i;
            }
        }
        path.move(x[start],y[start]);
        int from=start;
        for (int end=start+1;end<=start+n;end++) {
            if (end<start+n && !corner[index(end)]) continue;
            // A continuous curve can wrap around the start of the input ring.
            fit(from,end,0);
            from=end;
        }
        path.close();
    }

    private void align(int a,int b,double[] values) {
        if (b-a<5 || Math.abs(values[index(a)]-values[index(b)])>1.1) return;
        int margin=Math.min(3,(b-a)/3);
        double sum=0;
        for (int i=a+margin;i<=b-margin;i++) sum+=values[index(i)];
        double line=sum/(b-a-2*margin+1);
        for (int i=a;i<=b;i++)
            if (Math.abs(values[index(i)]-line)>(i==a || i==b ? 1.1 : .6)) return;
        values[index(a)]=values[index(b)]=line;
    }

    private boolean oval(int left,int top,int right,int bottom) {
        double cx=(left+right)*.5, cy=(top+bottom)*.5, rx=cx-left, ry=cy-top;
        // Type often uses a slightly squarer oval. Fit its shoulders as well as
        // its extrema instead of forcing the counter of a letter into a circle.
        double best=.38*n, k=0;
        for (double power=2;power<=(fine ? 2.61 : 2);power+=.2) {
            double error=0;
            for (int i=0;i<n;i++) {
                double u=Math.abs(x[i]-cx)/rx, v=Math.abs(y[i]-cy)/ry;
                double d=(Math.pow(Math.pow(u,power)+Math.pow(v,power),1/power)-1)*Math.min(rx,ry);
                if (Math.abs(d)>1.75) { error=best; break; }
                error+=d*d;
            }
            if (error<best) {
                best=error;
                k=(Math.pow(.5,1/power)-.5)/.375;
            }
        }
        if (k==0) return false;
        double a=rx*k, b=ry*k;
        path.move(right,cy);
        path.cubic(right,cy+b,cx+a,bottom,cx,bottom);
        path.cubic(cx-a,bottom,left,cy+b,left,cy);
        path.cubic(left,cy-b,cx-a,top,cx,top);
        path.cubic(cx+a,top,right,cy-b,right,cy);
        path.close();
        return true;
    }

    // Estimate half coverage using both inks one sample inside the boundary. The original
    // JPEG, before palette reduction, contains information between integer pixel centres.
    private double offset(int i,int step,int pos,int size) {
        if (pos<2 || pos+1>=size || labels[i]!=labels[i+step] || labels[i-step]!=labels[i-2*step])
            return 0;
        int a=photo[i-2*step], b=photo[i+step], lo=photo[i-step], hi=photo[i];
        double contrast=0, delta=0, mid=0;
        for (int k=0;k<=16;k+=8) {
            int l=(a>>k)&255, r=(b>>k)&255, u=(lo>>k)&255, v=(hi>>k)&255;
            int d=r-l;
            contrast+=d*d;
            delta+=d*(v-u);
            mid+=d*(l+r-u-v);
        }
        if (contrast<900 || delta<contrast*.2) return 0;
        return Math.max(-.5,Math.min(.5,.5*mid/delta));
    }

    private int index(int i) { return (i+n)%n; }

    private double mean(double[] values,int i,int span) {
        double sum=0;
        for (int j=-span;j<span;j++) sum+=values[index(i+j)];
        return sum/(2*span);
    }

    private double turn(double[] mx,double[] my,int i,double a,double b,int span) {
        int p=index(i-span), q=index(i+span-1);
        double ax=a-mx[p], ay=b-my[p], bx=mx[q]-a, by=my[q]-b;
        return 1-(ax*bx+ay*by)/Math.max(.001,Math.hypot(ax,ay)*Math.hypot(bx,by));
    }

    // Split only at a genuine change of direction. Adjacent cubic segments share the
    // tangent at every smooth split. Original corners break that continuity intentionally.
    private void fit(int from,int end,int depth) {
        int a=index(from), b=index(end);
        int length=end-from;
        double dx=x[b]-x[a], dy=y[b]-y[a], chord=Math.hypot(dx,dy);
        if (depth>=18 || length<=2) {
            path.line(x[b],y[b]);
            return;
        }
        double max=0;
        int split=(from+end)/2;
        for (int j=from+1;j<end;j++) {
            int i=index(j);
            double px=x[i]-x[a], py=y[i]-y[a];
            double t=chord<.01 ? 0 : Math.max(0,Math.min(1,(px*dx+py*dy)/(chord*chord)));
            double dist=Math.hypot(px-t*dx,py-t*dy);
            if (dist>max) { max=dist; split=j; }
        }
        boolean straight=corner[a] && corner[b] && a!=b;
        if (straight && max<=(fine ? .82 : 1.7)
                || chord>(fine ? 12 : 26) && max<(fine ? .49 : 1.05)) {
            path.line(x[b],y[b]);
            return;
        }
        if (length<n && max>1.3 && !fine && length>=54 && arc(from,end)) return;
        if (max>(fine ? .48 : .82) || chord<.2) {
            // Prevent very unbalanced recursion on long, noisy, textured edges.
            if (split-from<length/12 || end-split<length/12) split=(from+end)/2;
            fit(from,split,depth+1);
            fit(split,end,depth+1);
            return;
        }
        if (max<.12 && length>10) {
            path.line(x[b],y[b]);
            return;
        }
        int span=Math.min(fine ? 5 : 10,Math.max(2,length/2));
        int l=index(from-span), r=index(from+span), u=index(end-span), v=index(end+span);
        double ax=corner[a] ? dx : x[r]-x[l], ay=corner[a] ? dy : y[r]-y[l];
        double bx=corner[b] ? dx : x[v]-x[u], by=corner[b] ? dy : y[v]-y[u];
        double sa=chord/(3*Math.max(.01,Math.hypot(ax,ay)));
        double sb=chord/(3*Math.max(.01,Math.hypot(bx,by)));
        // A tangent sampled across a missed corner can bend a straight stem.
        // Confine both handles to the local deviation from the chord.
        double bound=Math.max(.35,max*1.6)*chord;
        if (Math.abs(sa*(ax*dy-ay*dx))>bound || ax*dx+ay*dy<0) { ax=dx; ay=dy; sa=1.0/3; }
        if (Math.abs(sb*(bx*dy-by*dx))>bound || bx*dx+by*dy<0) { bx=dx; by=dy; sb=1.0/3; }
        path.cubic(x[a]+ax*sa,y[a]+ay*sa,x[b]-bx*sb,y[b]-by*sb,x[b],y[b]);
    }

    // Least-squares circle in centred coordinates. Fit *arcs* too, e.g. a ring obscured
    // by another mark or cut by the card edge. Reject flat, noisy or reversing curves.
    private boolean arc(int from,int end) {
        int length=end-from;
        boolean whole=length==n;
        double sx=0, sy=0;
        for (int j=from;j<end;j++) { sx+=x[index(j)]; sy+=y[index(j)]; }
        sx/=length; sy/=length;
        double xx=0, xy=0, yy=0, xz=0, yz=0;
        for (int j=from;j<end;j++) {
            double u=x[index(j)]-sx, v=y[index(j)]-sy, z=u*u+v*v;
            xx+=u*u; xy+=u*v; yy+=v*v; xz+=u*z; yz+=v*z;
        }
        double det=xx*yy-xy*xy;
        if (det<.0001*(xx+yy)*(xx+yy)) return false;
        double cx=sx+(xz*yy-yz*xy)/(2*det), cy=sy+(yz*xx-xz*xy)/(2*det);
        double radius=Math.sqrt((xx+yy)/length+(cx-sx)*(cx-sx)+(cy-sy)*(cy-sy));
        if (radius<3 || radius>length*3) return false;
        double error=0, sweep=0;
        for (int j=from;j<=end;j++) {
            int i=index(j);
            double u=x[i]-cx, v=y[i]-cy;
            double d=Math.abs(Math.hypot(u,v)-radius);
            if (d>(whole ? Math.min(5,radius*.09) : 1.8)) return false;
            error+=d*d;
            if (j>from) {
                int prev=index(j-1);
                sweep+=(x[prev]-cx)*v-(y[prev]-cy)*u;
            }
        }
        sweep/=radius*radius;
        if (error/length>(whole ? .40 : .30) || Math.abs(sweep)<.3) return false;
        int a=index(from), b=index(end);
        double angle=Math.atan2(y[a]-cy,x[a]-cx);
        double total=Math.atan2(y[b]-cy,x[b]-cx)-angle;
        if (sweep>0 && total<=0) total+=2*Math.PI;
        if (sweep<0 && total>=0) total-=2*Math.PI;
        if (Math.abs(total-sweep)>.15) return false;
        int steps=(int)Math.ceil(Math.abs(total)/(Math.PI/3));
        double step=total/steps, handle=4.0/3*Math.tan(step/4)*radius;
        double firstX=whole ? cx+radius*Math.cos(angle) : x[a];
        double firstY=whole ? cy+radius*Math.sin(angle) : y[a];
        if (whole) path.move(firstX,firstY);
        double px=firstX, py=firstY;
        for (int k=1;k<=steps;k++) {
            double next=angle+step;
            double u=k==steps ? (whole ? firstX : x[b]) : cx+radius*Math.cos(next);
            double v=k==steps ? (whole ? firstY : y[b]) : cy+radius*Math.sin(next);
            path.cubic(px-handle*Math.sin(angle),py+handle*Math.cos(angle),
                    u+handle*Math.sin(next),v-handle*Math.cos(next),u,v);
            px=u; py=v; angle=next;
        }
        if (whole) path.close();
        return true;
    }
}
