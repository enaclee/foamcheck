package com.enaclee.foamcheck;

import android.app.*;
import android.os.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.provider.MediaStore;
import android.view.*;
import android.widget.*;
import androidx.core.content.FileProvider;
import org.opencv.android.OpenCVLoader;
import org.opencv.core.Point;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private static final int PHOTO=101,VIDEO=102;
    private static final int BG=0xfff5f6f7,INK=0xff17212b,ACCENT=0xff175f52;
    private LinearLayout body; private File root,draft; private boolean searching,ready,busy;
    private String screen="home",quality="Годная";
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private int dp(float x){return Math.round(x*getResources().getDisplayMetrics().density);}
    @Override public void onCreate(Bundle b){super.onCreate(b);root=new File(getFilesDir(),"captures");root.mkdirs();
        try{ready=OpenCVLoader.initLocal();if(ready)org.opencv.core.Core.setNumThreads(Math.max(1,Math.min(4,Runtime.getRuntime().availableProcessors())));}catch(LinkageError|RuntimeException e){ready=false;}
        if(b!=null){String d=b.getString("draft");if(d!=null)draft=new File(root,d);searching=b.getBoolean("searching");quality=b.getString("quality","Годная");screen=b.getString("screen","home");}
        if(!ready){layout("FoamCheck");label("Не удалось загрузить OpenCV. Проверьте сборку приложения.");return;}
        if(screen.equals("waitingPhoto")||screen.equals("waitingVideo")){layout("Камера");label("Ожидание результата камеры");button("Вернуться",()->abandon());}
        else if(draft!=null&&draft.isDirectory()&&new File(draft,"crop.png").isFile()&&!searching&&new File(draft,"features.bin").isFile())review();
        else if(draft!=null&&draft.isDirectory()&&new File(draft,"photo.jpg").length()>0&&!screen.equals("waitingPhoto"))openCrop();
        else home();
    }
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);if(draft!=null)b.putString("draft",draft.getName());b.putBoolean("searching",searching);b.putString("quality",quality);b.putString("screen",screen);}
    @Override protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
    private void layout(String title){ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setBackgroundColor(BG);body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(18),dp(18),dp(18),dp(24));scroll.addView(body);setContentView(scroll);if(Build.VERSION.SDK_INT>=35){scroll.setOnApplyWindowInsetsListener((v,insets)->{android.graphics.Insets s=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(s.left,s.top,s.right,s.bottom);return insets;});scroll.requestApplyInsets();}TextView t=label(title);t.setTextSize(27);t.setTypeface(null,Typeface.BOLD);}
    private TextView label(String t){TextView v=new TextView(this);v.setText(t);v.setTextSize(16);v.setTextColor(INK);v.setPadding(0,dp(8),0,dp(8));body.addView(v);return v;}
    private Button button(String t,Runnable r){Button b=new Button(this);b.setAllCaps(false);b.setText(t);b.setTextColor(ACCENT);b.setTextSize(16);b.setMinHeight(dp(52));body.addView(b,new LinearLayout.LayoutParams(-1,-2));b.setOnClickListener(v->{if(!busy)r.run();});return b;}
    private void home(){screen="home";layout("FoamCheck");label("Контроль качества пены · локальный журнал");button("Новая проверка",()->start(false));button("Найти по оттиску",()->start(true));button("История · "+records().size(),this::history);label("Снимай оттиск целиком, с небольшим запасом по краям. Ориентация телефона любая. Поиск запускается автоматически; найденные совпадения требуют подтверждения.");label("Данные остаются в приложении. Удаление приложения удалит журнал; не используйте прототип как единственное производственное доказательство.");}
    private void start(boolean find){searching=find;quality="Годная";draft=new File(root,"draft-"+UUID.randomUUID());if(!draft.mkdirs()){message("Не удалось создать папку");return;}capture(PHOTO);}
    private Uri uri(File f){return FileProvider.getUriForFile(this,getPackageName()+".files",f);}
    private void capture(int kind){if(draft==null)return;if(kind==PHOTO){for(String name:new String[]{"crop.png","features.bin","video.mp4","quality-note.txt"}){File old=new File(draft,name);if(old.exists()&&!old.delete()){message("Не удалось удалить прежний черновик");return;}}}File out=new File(draft,kind==PHOTO?"photo.jpg":"pending-video.mp4");if(out.exists()&&!out.delete()){message("Не удалось заменить файл");return;}
        try{if(!out.createNewFile())throw new IOException("Файл уже существует");Uri u=uri(out);Intent i=new Intent(kind==PHOTO?MediaStore.ACTION_IMAGE_CAPTURE:MediaStore.ACTION_VIDEO_CAPTURE);i.putExtra(MediaStore.EXTRA_OUTPUT,u);i.setClipData(ClipData.newRawUri("capture",u));i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);if(kind==VIDEO){i.putExtra(MediaStore.EXTRA_VIDEO_QUALITY,1);}
            screen=kind==PHOTO?"waitingPhoto":"waitingVideo";startActivityForResult(i,kind);
        }catch(Exception e){message("Камера недоступна: "+e.getMessage());if(kind==VIDEO)review();else abandon();}}
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request!=PHOTO&&request!=VIDEO)return;if(draft==null){home();return;}
        File out=new File(draft,request==PHOTO?"photo.jpg":"pending-video.mp4");if(result!=RESULT_OK){out.delete();if(request==VIDEO)review();else abandon();return;}
        try{if(out.length()==0&&data!=null&&data.getData()!=null){try(InputStream in=getContentResolver().openInputStream(data.getData());OutputStream dest=new FileOutputStream(out)){if(in==null)throw new IOException("Камера не вернула файл");byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1)dest.write(b,0,n);}}
            if(out.length()==0)throw new IOException("Камера не сохранила файл");if(request==PHOTO)openCrop();else{android.media.MediaMetadataRetriever mm=new android.media.MediaMetadataRetriever();try{mm.setDataSource(out.getAbsolutePath());String duration=mm.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);if(duration==null||Long.parseLong(duration)<=0)throw new IOException("Видео не читается");}finally{mm.release();}java.nio.file.Files.move(out.toPath(),new File(draft,"video.mp4").toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);review();}
        }catch(Exception e){message(e.getMessage());if(request==VIDEO){out.delete();review();}else abandon();}}
    private Bitmap decode(File f)throws IOException{return decode(f,3000);}
    private Bitmap decode(File f,int maxSide)throws IOException{return ImageDecoder.decodeBitmap(ImageDecoder.createSource(f),(d,info,source)->{d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);int w=info.getSize().getWidth(),h=info.getSize().getHeight();double s=Math.min(1,(double)maxSide/Math.max(w,h));d.setTargetSize(Math.max(1,(int)(w*s)),Math.max(1,(int)(h*s)));});}
    private void openCrop(){openCrop(false);}
    private void openCrop(boolean manual){
        screen="crop";File folder=draft,photo=new File(folder,"photo.jpg");boolean automatic=searching&&!manual;
        layout(automatic?"Автоматический поиск":"Сканирование");TextView status=label("Выделение оттиска…");busy=true;
        worker.execute(()->{
            Bitmap image=null;
            try{
                image=decode(photo);
                if(automatic){
                    if(autoSearch(image,folder,status)){image.recycle();return;}
                }
                Point[] p=null;try{p=Region.propose(image);}catch(RuntimeException ignored){}
                Bitmap shown=image;Point[] proposal=p;
                onUi(()->showCrop(shown,proposal,automatic?"Не удалось автоматически выделить пригодный оттиск. Пересними крупнее или уточни область вручную.":null));
            }catch(InterruptedException e){Thread.currentThread().interrupt();if(image!=null)image.recycle();}
            catch(Exception e){if(image!=null)image.recycle();onUi(()->{message("Ошибка сканирования: "+e.getMessage());abandon();});}
        });
    }
    private void persistSearchCrop(Bitmap crop,Scanner.Sample sample,File folder)throws IOException{
        File note=new File(folder,"quality-note.txt");String warning=sample.qualityWarning();
        File tmp=new File(folder,"auto-crop.tmp");
        try(FileOutputStream out=new FileOutputStream(tmp)){
            if(!crop.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException("Не удалось сохранить снимок");out.getFD().sync();
        }
        java.nio.file.Files.move(tmp.toPath(),new File(folder,"crop.png").toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        if(warning!=null)java.nio.file.Files.write(note.toPath(),warning.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        else if(note.exists()&&!note.delete())throw new IOException("Не удалось обновить оценку качества");
    }
    private boolean autoSearch(Bitmap image,File folder,TextView status)throws Exception{
        List<Point[]> proposals=Region.proposals(image,5);
        ArrayList<File> all=records();SearchOutcome chosen=null;
        int candidate=0;
        for(Point[] corners:proposals){
            if(Thread.currentThread().isInterrupted())throw new InterruptedException();
            final int step=++candidate;final String prefix="Вариант "+step+" / "+proposals.size()+" · ";
            runOnUiThread(()->status.setText(prefix+"проверка оттиска…"));
            Bitmap crop;
            try{crop=Region.rectify(image,corners);}catch(IllegalArgumentException e){continue;}
            try{
                try(Scanner.Sample sample=Scanner.prepare(crop)){
                    if(sample.error!=null)continue;
                    SearchOutcome current=compareJournal(sample,all,status,prefix);
                    if(chosen==null||!current.hits.isEmpty()){
                        persistSearchCrop(crop,sample,folder);chosen=current;
                    }
                    // A candidate is only a possible match, never a proof of identity.
                    if(!current.hits.isEmpty()||all.isEmpty())break;
                }
            }finally{crop.recycle();}
        }
        if(chosen==null)return false;
        SearchOutcome result=chosen;
        onUi(()->results(result.hits,all.size(),result.failed));return true;
    }
    private void onUi(Runnable r){runOnUiThread(()->{if(!isFinishing()&&!isDestroyed()){busy=false;r.run();}});}
    private void showCrop(Bitmap image,Point[] p){showCrop(image,p,null);}
    private void showCrop(Bitmap image,Point[] p,String reason){screen="crop";layout(searching?"Уточнение оттиска":"Подтверди оттиск");if(reason!=null){label(reason);button("Повторить автоматическое сканирование",()->capture(PHOTO));}label("Рамка должна охватывать весь оттиск. При необходимости перетаскивай углы или выбери область вручную.");CropView view=new CropView(image,p);body.addView(view,new LinearLayout.LayoutParams(-1,dp(400)));button("Использовать оттиск",()->{Point[] corners=view.points();if(corners==null){message("Отметь четыре угла");return;}processCrop(image,corners);});button("Выбрать вручную",view::reset);button("Переснять",()->capture(PHOTO));button("Отмена",this::abandon);}
    private void processCrop(Bitmap image,Point[] p){busy=true;layout("Проверка снимка");label("Резкость, контраст и особенности оттиска…");File f=new File(draft,"crop.png");worker.execute(()->{try{Bitmap c=Region.rectify(image,p);try{try(Scanner.Sample sample=Scanner.prepare(c)){if(sample.error!=null)throw new IOException(sample.error);if(!searching)Scanner.store(sample,new File(f.getParentFile(),"features.bin"));File note=new File(f.getParentFile(),"quality-note.txt");String warning=sample.qualityWarning();if(warning!=null){java.nio.file.Files.write(note.toPath(),warning.getBytes(java.nio.charset.StandardCharsets.UTF_8));}else if(note.exists()&&!note.delete())throw new IOException("Не удалось обновить оценку качества");}try(FileOutputStream out=new FileOutputStream(f)){if(!c.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException("Не удалось сохранить снимок");out.getFD().sync();}}finally{c.recycle();}image.recycle();onUi(()->{if(searching)search();else review();});}catch(Exception e){onUi(()->{message(e.getMessage());showCrop(image,p);});}});}
    private void showQualityNote(File folder){try{File note=new File(folder,"quality-note.txt");if(note.isFile()&&note.length()<4096)label(new String(java.nio.file.Files.readAllBytes(note.toPath()),java.nio.charset.StandardCharsets.UTF_8));}catch(IOException ignored){}}
    private void review(){screen="review";layout("Проверка детали");File crop=new File(draft,"crop.png");preview(crop);showQualityNote(draft);label("Оттиск сохранён в черновике. Запиши видео проверки, начиная с самой маркировки и не прерывая запись до показа всей детали.");RadioGroup group=new RadioGroup(this);for(String s:new String[]{"Годная","Брак"}){RadioButton r=new RadioButton(this);r.setId(View.generateViewId());r.setText(s);group.addView(r);r.setChecked(s.equals(quality));r.setOnClickListener(v->quality=s);}body.addView(group);File video=new File(draft,"video.mp4");if(video.length()>0){button("Посмотреть видео",()->play(video,this::review));button("Сохранить проверку",this::save);}button(video.length()>0?"Перезаписать видео":"Записать видео",()->capture(VIDEO));button("Отмена",this::abandon);}
    private void save(){try{File video=new File(draft,"video.mp4"),crop=new File(draft,"crop.png");if(video.length()==0||crop.length()==0||!new File(draft,"features.bin").isFile())throw new IOException("Нужны снимок, оттиск и видео");android.media.MediaMetadataRetriever mm=new android.media.MediaMetadataRetriever();try{mm.setDataSource(video.getAbsolutePath());String duration=mm.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);if(duration==null||Long.parseLong(duration)<=0)throw new IOException("Видео не читается");}finally{mm.release();}JSONObject m=new JSONObject();m.put("created",System.currentTimeMillis());m.put("quality",quality);m.put("version",1);try(FileOutputStream out=new FileOutputStream(new File(draft,"record.json"))){out.write(m.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));out.getFD().sync();}File dest=new File(root,"record-"+draft.getName().substring(6));if(!draft.renameTo(dest))throw new IOException("Не удалось сохранить запись");draft=null;home();message("Проверка сохранена");}catch(Exception e){message(e.getMessage());}}
    private ArrayList<File> records(){ArrayList<File> a=new ArrayList<>();File[] fs=root.listFiles();if(fs!=null)for(File f:fs)if(f.isDirectory()&&f.getName().startsWith("record-")&&new File(f,"record.json").isFile())a.add(f);a.sort((x,y)->Long.compare(y.lastModified(),x.lastModified()));return a;}
    private String description(File f){try{JSONObject m=new JSONObject(new String(java.nio.file.Files.readAllBytes(new File(f,"record.json").toPath()),java.nio.charset.StandardCharsets.UTF_8));return m.optString("quality","Неизвестно")+" · "+new SimpleDateFormat("dd.MM.yyyy HH:mm:ss",Locale.getDefault()).format(new Date(m.getLong("created")));}catch(Exception e){return "Запись с повреждёнными метаданными";}}
    private void history(){screen="history";layout("История проверок");ArrayList<File> a=records();if(a.isEmpty())label("Пока нет проверок");for(File f:a){button(description(f),()->detail(f,this::history));}button("На главную",this::home);}
    private void preview(File f){try{Bitmap b=decode(f,720);ImageView i=new ImageView(this);i.setImageBitmap(b);i.setAdjustViewBounds(true);i.setMaxHeight(dp(170));body.addView(i,new LinearLayout.LayoutParams(-1,-2));}catch(Exception e){label("Снимок недоступен");}}
    private void detail(File f,Runnable back){layout("Запись проверки");label(description(f));preview(new File(f,"crop.png"));showQualityNote(f);button("Видео проверки",()->play(new File(f,"video.mp4"),()->detail(f,back)));button("Назад",back);}
    private void play(File f,Runnable back){layout("Видео проверки");VideoView v=new VideoView(this);body.addView(v,new LinearLayout.LayoutParams(-1,dp(320)));MediaController c=new MediaController(this);c.setAnchorView(v);v.setMediaController(c);v.setVideoURI(uri(f));v.setOnErrorListener((mp,what,extra)->{message("Не удалось воспроизвести видео");return true;});v.setOnPreparedListener(mp->v.start());button("Назад",()->{v.stopPlayback();back.run();});}
    private static final class Hit{final File f;final Scanner.Match m;Hit(File f,Scanner.Match m){this.f=f;this.m=m;}}
    private Scanner.Sample reference(File f)throws IOException{File cache=new File(f,"features.bin");if(cache.isFile())try{return Scanner.load(cache);}catch(Exception ignored){}Bitmap b=decode(new File(f,"crop.png"));try{return Scanner.prepare(b);}finally{b.recycle();}}
    private static final class SearchOutcome{
        final ArrayList<Hit> hits;final int failed;
        SearchOutcome(ArrayList<Hit> h,int f){hits=h;failed=f;}
    }
    private SearchOutcome compareJournal(Scanner.Sample a,ArrayList<File> all,TextView status,String prefix)throws InterruptedException{
        ArrayList<Hit> hits=new ArrayList<>();int failed=0,done=0;
        for(File f:all){
            if(Thread.currentThread().isInterrupted())throw new InterruptedException();
            try(Scanner.Sample s=reference(f)){
                if(s.error!=null)failed++;
                else{Scanner.Match m=Scanner.compare(a,s);if(m.plausible())hits.add(new Hit(f,m));}
            }catch(Exception e){failed++;}
            int n=++done;
            if(n==all.size()||n%10==0||n==1)runOnUiThread(()->status.setText(prefix+"сравнение: "+n+" / "+all.size()));
        }
        hits.sort((x,y)->Double.compare(y.m.score,x.m.score));return new SearchOutcome(hits,failed);
    }
    private void search(){
        screen="search";layout("Поиск оттиска");TextView status=label("Сравнение с локальным журналом…");busy=true;
        File query=new File(draft,"crop.png");ArrayList<File> all=records();
        worker.execute(()->{
            try{
                Bitmap q=decode(query);
                SearchOutcome outcome;
                try(Scanner.Sample a=Scanner.prepare(q)){
                    if(a.error!=null)throw new IOException(a.error);
                    outcome=compareJournal(a,all,status,"");
                }finally{q.recycle();}
                onUi(()->results(outcome.hits,all.size(),outcome.failed));
            }catch(InterruptedException e){Thread.currentThread().interrupt();}
            catch(Exception e){onUi(()->{message(e.getMessage());abandon();});}
        });
    }
    private void results(ArrayList<Hit> hits,int total,int failed){screen="results";layout("Результаты поиска");label("Текущий оттиск");preview(new File(draft,"crop.png"));showQualityNote(draft);if(hits.isEmpty())label("Убедительных совпадений не найдено. Это не доказывает, что деталь ранее не проверялась.");else{boolean ambiguous=hits.size()>1&&hits.get(0).m.score-hits.get(1).m.score<.08;label(ambiguous?"Несколько похожих оттисков. Сравни снимки и видео вручную.":"Найдены возможные совпадения. Это не подтверждённая идентичность детали.");for(Hit hit:hits){label(description(hit.f));preview(new File(hit.f,"crop.png"));label(String.format(Locale.US,"Индекс сходства %.2f · детали %.2f · %d точек",hit.m.score,hit.m.detail,hit.m.inliers));button("Открыть видео и запись",()->detail(hit.f,()->results(hits,total,failed)));}}label("Сравнено: "+(total-failed)+" из "+total+". Ошибок чтения: "+failed);button("Новый поиск",()->{cleanup();start(true);});button("Уточнить область (необязательно)",()->openCrop(true));button("На главную",this::abandon);}
    private void cleanup(){if(draft!=null&&draft.getName().startsWith("draft-")){File[] fs=draft.listFiles();if(fs!=null)for(File f:fs)f.delete();draft.delete();}draft=null;}
    private void abandon(){cleanup();home();}
    private void message(String s){Toast.makeText(this,s==null?"Неизвестная ошибка":s,Toast.LENGTH_LONG).show();}
    @Override public void onBackPressed(){if(busy)return;if(draft!=null)new AlertDialog.Builder(this).setMessage("Отменить текущую операцию?").setNegativeButton("Нет",null).setPositiveButton("Да",(d,w)->abandon()).show();else if(!screen.equals("home"))home();else super.onBackPressed();}
    private final class CropView extends View {
        final Bitmap image;final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);final ArrayList<Point> corners=new ArrayList<>();float scale,dx,dy;int dragging=-1;
        CropView(Bitmap b,Point[] p){super(MainActivity.this);image=b;if(p!=null)for(Point x:p)corners.add(new Point(x.x,x.y));}
        void reset(){corners.clear();invalidate();}
        Point[] points(){if(corners.size()!=4)return null;Point[] copy=new Point[4];for(int i=0;i<4;i++)copy[i]=new Point(corners.get(i).x,corners.get(i).y);return copy;}
        @Override protected void onDraw(Canvas c){super.onDraw(c);c.drawColor(0xff20262b);scale=Math.min(getWidth()/(float)image.getWidth(),getHeight()/(float)image.getHeight());dx=(getWidth()-scale*image.getWidth())/2;dy=(getHeight()-scale*image.getHeight())/2;paint.setColor(Color.WHITE);paint.setStyle(Paint.Style.FILL);c.drawBitmap(image,null,new RectF(dx,dy,dx+scale*image.getWidth(),dy+scale*image.getHeight()),paint);paint.setColor(0xff5dffd7);paint.setStrokeWidth(dp(2));paint.setStyle(Paint.Style.STROKE);Point[] p=points();if(p!=null){try{p=Region.order(p);}catch(Exception ignored){}Path path=new Path();path.moveTo(dx+(float)p[0].x*scale,dy+(float)p[0].y*scale);for(int i=1;i<4;i++)path.lineTo(dx+(float)p[i].x*scale,dy+(float)p[i].y*scale);path.close();c.drawPath(path,paint);}paint.setStyle(Paint.Style.FILL);for(Point x:corners)c.drawCircle(dx+(float)x.x*scale,dy+(float)x.y*scale,dp(7),paint);}
        @Override public boolean onTouchEvent(android.view.MotionEvent e){if(scale<=0)return false;float x=e.getX(),y=e.getY();Point p=new Point(Math.max(0,Math.min(image.getWidth()-1,(x-dx)/scale)),Math.max(0,Math.min(image.getHeight()-1,(y-dy)/scale)));switch(e.getActionMasked()){case MotionEvent.ACTION_DOWN:getParent().requestDisallowInterceptTouchEvent(true);dragging=-1;double best=dp(35);for(int i=0;i<corners.size();i++){Point a=corners.get(i);double d=Math.hypot(x-dx-a.x*scale,y-dy-a.y*scale);if(d<best){best=d;dragging=i;}}if(dragging<0&&corners.size()<4){corners.add(p);dragging=corners.size()-1;}invalidate();return true;case MotionEvent.ACTION_MOVE:if(dragging>=0){corners.set(dragging,p);invalidate();}return true;case MotionEvent.ACTION_UP:case MotionEvent.ACTION_CANCEL:dragging=-1;getParent().requestDisallowInterceptTouchEvent(false);performClick();return true;}return true;}
        @Override public boolean performClick(){super.performClick();return true;}
    }
}
