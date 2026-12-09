package com.enaclee.foamcheck;

import android.graphics.Bitmap;
import org.opencv.android.Utils;
import org.opencv.core.*;
import org.opencv.imgproc.Imgproc;
import java.util.*;

/** Orientation-independent proposal; operator always confirms the selected stamp. */
public final class Region {
    private static double distance(Point a,Point b){return Math.hypot(a.x-b.x,a.y-b.y);}
    public static Point[] order(Point[] input){
        if(input.length!=4)throw new IllegalArgumentException("Нужны четыре угла");
        Point[] p=input.clone(); double cx=0,cy=0;for(Point a:p){cx+=a.x/4;cy+=a.y/4;}final double x=cx,y=cy;
        Arrays.sort(p,Comparator.comparingDouble(a->Math.atan2(a.y-y,a.x-x)));
        for(int i=0;i<4;i++){Point a=p[i],b=p[(i+1)%4],c=p[(i+2)%4];if((b.x-a.x)*(c.y-b.y)-(b.y-a.y)*(c.x-b.x)<=1)throw new IllegalArgumentException("Рамка должна быть выпуклой");}
        if(distance(p[0],p[1])+distance(p[2],p[3])<distance(p[1],p[2])+distance(p[3],p[0]))p=new Point[]{p[1],p[2],p[3],p[0]};
        return p;
    }
    public static Point[] propose(Bitmap bitmap){
        Mat rgba=new Mat(),gray=new Mat(),small=new Mat(),bg=new Mat(),diff=new Mat(),mask=new Mat(),hier=new Mat(),k=null,k2=null;
        List<MatOfPoint> contours=new ArrayList<>();Bitmap reduced=bitmap;
        try{double s=Math.min(1,900.0/Math.max(bitmap.getWidth(),bitmap.getHeight()));if(s<1)reduced=Bitmap.createScaledBitmap(bitmap,Math.max(1,(int)Math.round(bitmap.getWidth()*s)),Math.max(1,(int)Math.round(bitmap.getHeight()*s)),true);Utils.bitmapToMat(reduced,rgba);Imgproc.cvtColor(rgba,small,Imgproc.COLOR_RGBA2GRAY);Imgproc.GaussianBlur(small,bg,new Size(0,0),12);Core.subtract(bg,small,diff);Imgproc.threshold(diff,mask,9,255,Imgproc.THRESH_BINARY);
            k=Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE,new Size(19,19));k2=Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE,new Size(5,5));Imgproc.morphologyEx(mask,mask,Imgproc.MORPH_CLOSE,k);Imgproc.morphologyEx(mask,mask,Imgproc.MORPH_OPEN,k2);Imgproc.findContours(mask,contours,hier,Imgproc.RETR_EXTERNAL,Imgproc.CHAIN_APPROX_SIMPLE);
            RotatedRect best=null;double score=0;
            for(MatOfPoint c:contours){MatOfPoint2f f=new MatOfPoint2f(c.toArray());RotatedRect r;try{r=Imgproc.minAreaRect(f);}finally{f.release();}
                double w=Math.max(r.size.width,r.size.height),h=Math.min(r.size.width,r.size.height),area=Imgproc.contourArea(c);
                if(h<25||w/h<1.6||w/h>8||area<small.total()*.009||area/(w*h)<.28)continue;
                double center=1-Math.min(.65,Math.hypot(r.center.x/small.cols()-.5,r.center.y/small.rows()-.5));double v=area*center;
                if(v>score){best=r;score=v;}
            }
            if(best==null)return null;best.size=new Size(best.size.width*1.07,best.size.height*1.12);Point[] p=new Point[4];best.points(p);
            for(Point a:p){a.x=Math.max(0,Math.min(bitmap.getWidth()-1,a.x*bitmap.getWidth()/reduced.getWidth()));a.y=Math.max(0,Math.min(bitmap.getHeight()-1,a.y*bitmap.getHeight()/reduced.getHeight()));}
            return order(p);
        }finally{if(reduced!=bitmap)reduced.recycle();for(Mat m:new Mat[]{rgba,gray,small,bg,diff,mask,hier})m.release();if(k!=null)k.release();if(k2!=null)k2.release();for(Mat c:contours)c.release();}
    }
    public static Bitmap rectify(Bitmap bitmap,Point[] corners){
        Point[] p=order(corners);int w=(int)Math.round((distance(p[0],p[1])+distance(p[2],p[3]))/2),h=(int)Math.round((distance(p[1],p[2])+distance(p[3],p[0]))/2);
        if(w<650||h<130||w/(double)h<1.6||w/(double)h>7.5)throw new IllegalArgumentException("Весь оттиск должен быть крупным. Приблизьте камеру и повторите снимок.");
        double scale=Math.min(1,1600.0/w);w=(int)(w*scale);h=(int)(h*scale);
        Mat src=new Mat(),out=new Mat(),matrix=null;MatOfPoint2f a=new MatOfPoint2f(p),b=new MatOfPoint2f(new Point(0,0),new Point(w-1,0),new Point(w-1,h-1),new Point(0,h-1));
        try{Utils.bitmapToMat(bitmap,src);matrix=Imgproc.getPerspectiveTransform(a,b);Imgproc.warpPerspective(src,out,matrix,new Size(w,h),Imgproc.INTER_LINEAR);Bitmap result=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);Utils.matToBitmap(out,result);return result;}
        finally{src.release();out.release();a.release();b.release();if(matrix!=null)matrix.release();}
    }
}
