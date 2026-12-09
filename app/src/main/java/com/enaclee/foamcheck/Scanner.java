package com.enaclee.foamcheck;

import android.graphics.Bitmap;
import org.opencv.android.Utils;
import org.opencv.core.*;
import org.opencv.imgproc.Imgproc;
import org.opencv.features2d.*;
import org.opencv.calib3d.Calib3d;
import java.util.*;
import java.io.*;

/** Experimental visual retrieval, never a proof of physical identity. */
public final class Scanner {
    public static final int WIDTH=900;
    public static final class Sample implements AutoCloseable {
        final Mat gray, normalized, descriptors; final MatOfKeyPoint keypoints;
        public final double contrast, sharpness; public final String error;
        Sample(Mat g,Mat n,Mat d,MatOfKeyPoint k,double c,double s,String e){gray=g;normalized=n;descriptors=d;keypoints=k;contrast=c;sharpness=s;error=e;}
        public String qualityWarning(){return error==null&&sharpness<35?"Оттиск принят после нормализации контраста. Мелкие детали могут быть менее различимы; при поиске сравнивайте кандидатов вручную.":null;}
        public void close(){gray.release();normalized.release();descriptors.release();keypoints.release();}
    }
    public static Sample prepare(Bitmap bitmap) {
        Mat rgba=new Mat(), raw=new Mat(), gray=new Mat(), norm=new Mat(), desc=new Mat(), lap=new Mat(), empty=new Mat();
        MatOfKeyPoint kp=new MatOfKeyPoint(); MatOfDouble mean=new MatOfDouble(),sd=new MatOfDouble();
        double contrast=0,sharpness=0; String error=null;
        try {
            Utils.bitmapToMat(bitmap,rgba); Imgproc.cvtColor(rgba,raw,Imgproc.COLOR_RGBA2GRAY);
            double ratio=(double)raw.cols()/raw.rows();
            if(raw.cols()<650||raw.rows()<130||ratio<1.6||ratio>7.5) error="Снимите весь оттиск крупно, в пределах рамки (не менее 650 × 130 пикселей).";
            if(error==null){
                Imgproc.resize(raw,gray,new Size(WIDTH,Math.round(WIDTH/ratio)),0,0,raw.cols()>WIDTH?Imgproc.INTER_AREA:Imgproc.INTER_LINEAR);
                byte[] pixels=new byte[(int)gray.total()];gray.get(0,0,pixels);int[] hist=new int[256];for(byte b:pixels)hist[b&255]++;
                int p5=percentile(hist,pixels.length,.05),p95=percentile(hist,pixels.length,.95);contrast=p95-p5;
                Imgproc.Laplacian(gray,lap,CvType.CV_64F);Core.meanStdDev(lap,mean,sd);sharpness=Math.pow(sd.toArray()[0],2);
                if(contrast<18) error="Оттиск слишком бледный или освещение недостаточное.";
                else if(p95<55||p5>235||hist[255]>pixels.length*.25)error="Слишком темно или есть пересвет.";
                if(error==null){
                    CLAHEApply(gray,norm);
                    SIFT sift=SIFT.create(1200,3,.018,10,1.6); try{sift.detectAndCompute(norm,empty,kp,desc);}finally{sift.clear();}
                    Imgproc.Laplacian(norm,lap,CvType.CV_64F);Core.meanStdDev(lap,mean,sd);double normalizedSharpness=Math.pow(sd.toArray()[0],2);
                    if(kp.rows()<45||desc.empty()||kp.rows()>2500) error="Недостаточно различимых деталей. Повторите снимок.";
                    else if(normalizedSharpness<3||(normalizedSharpness<12&&kp.rows()<120))error="После усиления контраста недостаточно чётких деталей. Повторите снимок.";
                    else {double minX=gray.cols(),minY=gray.rows(),maxX=0,maxY=0;for(KeyPoint point:kp.toArray()){minX=Math.min(minX,point.pt.x);minY=Math.min(minY,point.pt.y);maxX=Math.max(maxX,point.pt.x);maxY=Math.max(maxY,point.pt.y);}
                        if(maxX-minX<gray.cols()*.45||maxY-minY<gray.rows()*.35)error="Особенности сосредоточены в малой области. Снимите весь оттиск."; }
                }
            }
            return new Sample(gray,norm,desc,kp,contrast,sharpness,error);
        } catch(RuntimeException e){gray.release();norm.release();desc.release();kp.release();throw e;}
        finally{rgba.release();raw.release();lap.release();empty.release();mean.release();sd.release();}
    }
    private static void CLAHEApply(Mat g,Mat n){var c=Imgproc.createCLAHE(2.0,new Size(8,4));try{c.apply(g,n);}finally{c.collectGarbage();c.clear();}}
    private static int percentile(int[] hist,int n,double q){int s=0;for(int i=0;i<256;i++){s+=hist[i];if(s>=n*q)return i;}return 255;}
    /** Versioned lossless cache; original crop remains the source of truth. */
    public static void store(Sample s,File path)throws IOException{
        if(s.error!=null)throw new IOException(s.error);File tmp=new File(path.getParentFile(),path.getName()+".tmp");
        try(FileOutputStream file=new FileOutputStream(tmp);DataOutputStream out=new DataOutputStream(new BufferedOutputStream(file))){
            out.writeInt(0x46434b31);out.writeInt(s.gray.cols());out.writeInt(s.gray.rows());out.writeDouble(s.contrast);out.writeDouble(s.sharpness);
            byte[] g=new byte[(int)s.gray.total()];s.gray.get(0,0,g);out.write(g);
            KeyPoint[] kp=s.keypoints.toArray();out.writeInt(kp.length);
            for(KeyPoint k:kp){out.writeFloat((float)k.pt.x);out.writeFloat((float)k.pt.y);out.writeFloat(k.size);out.writeFloat(k.angle);out.writeFloat(k.response);out.writeInt(k.octave);out.writeInt(k.class_id);}
            if(s.descriptors.cols()!=128||s.descriptors.rows()!=kp.length)throw new IOException("Некорректные дескрипторы");float[] d=new float[kp.length*128];s.descriptors.get(0,0,d);for(float f:d)out.writeFloat(f);out.flush();file.getFD().sync();
        }catch(IOException e){tmp.delete();throw e;}
        if(!tmp.renameTo(path)){tmp.delete();throw new IOException("Не удалось записать кэш оттиска");}
    }
    public static Sample load(File path)throws IOException{
        Mat gray=new Mat(),norm=new Mat(),desc=new Mat();MatOfKeyPoint kp=new MatOfKeyPoint();boolean success=false;
        try(DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(path)))){
            if(in.readInt()!=0x46434b31)throw new IOException("Версия оттиска не поддерживается");int w=in.readInt(),h=in.readInt();double c=in.readDouble(),s=in.readDouble();
            if(w!=WIDTH||h<100||h>600||!Double.isFinite(c)||!Double.isFinite(s))throw new IOException("Повреждён заголовок");
            byte[] g=new byte[w*h];in.readFully(g);gray.create(h,w,CvType.CV_8UC1);gray.put(0,0,g);int n=in.readInt();if(n<45||n>2500)throw new IOException("Повреждено число точек");
            KeyPoint[] keys=new KeyPoint[n];for(int i=0;i<n;i++){float x=in.readFloat(),y=in.readFloat(),size=in.readFloat(),angle=in.readFloat(),response=in.readFloat();int octave=in.readInt(),id=in.readInt();if(!Float.isFinite(x)||!Float.isFinite(y)||!Float.isFinite(size)||!Float.isFinite(angle)||!Float.isFinite(response))throw new IOException("Повреждена точка");keys[i]=new KeyPoint(x,y,size,angle,response,octave,id);}
            kp.fromArray(keys);float[] d=new float[n*128];for(int i=0;i<d.length;i++){d[i]=in.readFloat();if(!Float.isFinite(d[i]))throw new IOException("Повреждён дескриптор");}if(in.read()!=-1)throw new IOException("Лишние данные в кэше");desc.create(n,128,CvType.CV_32F);desc.put(0,0,d);success=true;return new Sample(gray,norm,desc,kp,c,s,null);
        }finally{if(!success){gray.release();norm.release();desc.release();kp.release();}}
    }
    public static final class Match {
        public final int inliers; public final double score, detail, coverage;
        Match(int i,double s,double d,double c){inliers=i;score=s;detail=d;coverage=c;}
        public boolean plausible(){return inliers>=18&&detail>=.30&&coverage>=.55&&score>=.42;}
    }
    private static Match none(){return new Match(0,0,0,0);}
    private static Map<Integer,DMatch> ratio(List<MatOfDMatch> all){Map<Integer,DMatch> r=new HashMap<>();for(MatOfDMatch m:all){DMatch[] a=m.toArray();if(a.length>=2&&a[0].distance<.76*a[1].distance)r.put(a[0].queryIdx,a[0]);}return r;}
    public static Match compare(Sample a,Sample b){
        if(a.error!=null||b.error!=null)return none();
        BFMatcher matcher=BFMatcher.create(Core.NORM_L2,false);List<MatOfDMatch> ab=new ArrayList<>(),ba=new ArrayList<>();
        MatOfPoint2f from=new MatOfPoint2f(),to=new MatOfPoint2f(),corners=new MatOfPoint2f(),mapped=new MatOfPoint2f();
        Mat mask=new Mat(),h=null,warp=new Mat(),ones=new Mat(),valid=new Mat(),fa=new Mat(),fb=new Mat(),ga=new Mat(),gb=new Mat(),kernel=null;
        try{
            matcher.knnMatch(a.descriptors,b.descriptors,ab,2);matcher.knnMatch(b.descriptors,a.descriptors,ba,2);
            Map<Integer,DMatch> forward=ratio(ab),reverse=ratio(ba);KeyPoint[] ka=a.keypoints.toArray(),kb=b.keypoints.toArray();List<Point> x=new ArrayList<>(),y=new ArrayList<>();
            for(DMatch m:forward.values()){DMatch back=reverse.get(m.trainIdx);if(back!=null&&back.trainIdx==m.queryIdx){x.add(kb[m.trainIdx].pt);y.add(ka[m.queryIdx].pt);}}
            if(x.size()<18)return none();from.fromList(x);to.fromList(y);h=Calib3d.findHomography(from,to,Calib3d.RANSAC,3.0,mask);if(h.empty()||mask.empty()||!Core.checkRange(h))return none();
            byte[] keep=new byte[(int)mask.total()];mask.get(0,0,keep);int count=0;double minx=1e9,maxx=-1,miny=1e9,maxy=-1;for(int i=0;i<keep.length;i++)if(keep[i]!=0){count++;Point p=y.get(i);minx=Math.min(minx,p.x);maxx=Math.max(maxx,p.x);miny=Math.min(miny,p.y);maxy=Math.max(maxy,p.y);}
            if(count<18||count<.40*x.size()||maxx-minx<a.gray.cols()*.45||maxy-miny<a.gray.rows()*.35)return none();
            int w=b.gray.cols(),ht=b.gray.rows();corners.fromArray(new Point(0,0),new Point(w,0),new Point(w,ht),new Point(0,ht));Core.perspectiveTransform(corners,mapped,h);Point[] p=mapped.toArray();
            double area=0;for(int i=0;i<4;i++){Point u=p[i],v=p[(i+1)%4],z=p[(i+2)%4];if(!Double.isFinite(u.x)||!Double.isFinite(u.y)||Math.abs(u.x)>a.gray.cols()*2||Math.abs(u.y)>a.gray.rows()*2)return none();if((v.x-u.x)*(z.y-v.y)-(v.y-u.y)*(z.x-v.x)<=0)return none();area+=u.x*v.y-v.x*u.y;}
            double relative=area/(2*a.gray.total());if(relative<.55||relative>1.8)return none();
            Imgproc.warpPerspective(b.gray,warp,h,a.gray.size(),Imgproc.INTER_LINEAR);ones.create(b.gray.size(),CvType.CV_8UC1);ones.setTo(new Scalar(255));Imgproc.warpPerspective(ones,valid,h,a.gray.size(),Imgproc.INTER_NEAREST);kernel=Imgproc.getStructuringElement(Imgproc.MORPH_RECT,new Size(13,13));Imgproc.erode(valid,valid,kernel);
            double coverage=Core.countNonZero(valid)/(double)a.gray.total();if(coverage<.55)return none();
            a.gray.convertTo(fa,CvType.CV_32F);warp.convertTo(fb,CvType.CV_32F);Imgproc.GaussianBlur(fa,ga,new Size(0,0),3);Imgproc.GaussianBlur(fb,gb,new Size(0,0),3);Core.subtract(fa,ga,fa);Core.subtract(fb,gb,fb);
            double na=Core.norm(fa,Core.NORM_L2,valid),nb=Core.norm(fb,Core.NORM_L2,valid);double aa=na*na,bb=nb*nb;Core.multiply(fa,fb,ga);double cross=Core.mean(ga,valid).val[0]*Core.countNonZero(valid);
            double detail=aa>0&&bb>0?Math.max(0,Math.min(1,cross/Math.sqrt(aa*bb))):0;
            double score=.78*detail+.12*Math.min(1,count/100.0)+.10*coverage;
            return new Match(count,score,detail,coverage);
        }finally{matcher.clear();for(MatOfDMatch m:ab)m.release();for(MatOfDMatch m:ba)m.release();for(Mat m:new Mat[]{from,to,corners,mapped,mask,warp,ones,valid,fa,fb,ga,gb})m.release();if(h!=null)h.release();if(kernel!=null)kernel.release();}
    }
}
