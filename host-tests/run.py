"""Run production callbacks on a JVM with small Android/launcher doubles and the real Chain interface."""
from pathlib import Path
import sys, subprocess, tempfile

here = Path(__file__).resolve().parent
classes, api, android = [str(Path(p).resolve()) for p in sys.argv[1:]]
stubs = {
'android.content.Context': '''
  public final ContentResolver resolver = new ContentResolver();
  public ContentResolver getContentResolver(){return resolver;}
  public Context getApplicationContext(){return this;}
  public android.content.res.Resources getResources(){return null;}
''',
'android.content.ContentResolver': '''
  public final java.util.Map<String,byte[]> data = new java.util.HashMap<>();
  public int reads = 0;
  public java.io.InputStream openInputStream(android.net.Uri uri){
    reads++; byte[] b=data.get(uri.s); return b==null ? null : new java.io.ByteArrayInputStream(b);
  }
  public android.os.Bundle call(android.net.Uri u,String method,String key,android.os.Bundle b){return null;}
''',
'android.net.Uri': '''
  public String s;
  public static String encode(String s){return s;}
  public static Uri parse(String s){Uri u=new Uri(); u.s=s; return u;}
''',
'android.os.Bundle': '''
  java.util.Map<String,Object> d = new java.util.HashMap<>();
  public void putLong(String k,long v){d.put(k,v);}
  public void putInt(String k,int v){d.put(k,v);}
  public long getLong(String k,long v){return (long)d.getOrDefault(k,v);}
  public void putStringArrayList(String k,java.util.ArrayList<String> v){d.put(k,v);}
  @SuppressWarnings("unchecked") public java.util.ArrayList<String> getStringArrayList(String k){return (java.util.ArrayList<String>)d.get(k);}
''',
'android.content.ComponentName': '''
  String p,c;
  public ComponentName(String p,String c){this.p=p;this.c=c;}
  public String getPackageName(){return p;}
  public String flattenToString(){return p+"/"+c;}
  public boolean equals(Object o){return o instanceof ComponentName && ((ComponentName)o).flattenToString().equals(flattenToString());}
  public int hashCode(){return flattenToString().hashCode();}
''',
'android.content.pm.LauncherActivityInfo': '''
  android.content.ComponentName name;
  public LauncherActivityInfo(android.content.ComponentName name){this.name=name;}
  public android.content.ComponentName getComponentName(){return name;}
''',
'android.graphics.Bitmap': '''
  public int id,w,h; public boolean recycled;
  public Bitmap(int id,int w,int h){this.id=id;this.w=w;this.h=h;}
  public boolean isRecycled(){return recycled;}
  public int getWidth(){return w;}
  public int getHeight(){return h;}
  public int getAllocationByteCount(){return w*h*4;}
  public static Bitmap createScaledBitmap(Bitmap s,int w,int h,boolean filter){return new Bitmap(s.id,w,h);}
''',
'android.graphics.BitmapFactory': '''
  public static class Options {public boolean inJustDecodeBounds; public int outWidth,outHeight,inSampleSize;}
  public static Bitmap decodeStream(java.io.InputStream in){try{int id=in.read();return id>0?new Bitmap(id,512,512):null;}catch(Exception e){return null;}}
  public static Bitmap decodeFile(String name,Options opts){
    if(opts.inJustDecodeBounds){opts.outHeight=512;opts.outWidth=512;return null;}
    try(java.io.InputStream in=new java.io.FileInputStream(name)){return decodeStream(in);}catch(Exception e){return null;}
  }
''',
'android.graphics.drawable.Drawable': '',
'android.graphics.drawable.BitmapDrawable': 'public BitmapDrawable(android.content.res.Resources r,android.graphics.Bitmap bitmap){}',
'android.graphics.drawable.ColorDrawable': 'public ColorDrawable(int c){}',
'android.graphics.drawable.AdaptiveIconDrawable': 'public AdaptiveIconDrawable(Drawable bg,Drawable fg){}',
'android.graphics.drawable.InsetDrawable': 'public InsetDrawable(Drawable bg,float inset){}',
'android.util.Log': 'public static int w(String t,String m,Throwable e){return 0;}',
'android.util.LruCache': '''
  private java.util.Map<K,V> map = new java.util.HashMap<>();
  public LruCache(int size){} protected int sizeOf(K k,V v){return 1;}
  public V get(K k){return map.get(k);} public V put(K k,V v){return map.put(k,v);}
''',
}
with tempfile.TemporaryDirectory() as tmp:
    out=Path(tmp)
    files=[]
    for fullname,body in stubs.items():
        package,name=fullname.rsplit('.',1)
        suffix='<K,V>' if name=='LruCache' else ' extends Drawable' if name.endswith('Drawable') and name!='Drawable' else ''
        p=out/(name+'.java')
        p.write_text(f'package {package}; public class {name}{suffix} {{ {body} }}')
        files.append(str(p))
    cp=':'.join([tmp,classes,api,android])
    subprocess.run(['javac','-proc:none','-cp',cp,'-d',tmp,*files,str(here/'TestIcons.java')],check=True)
    subprocess.run(['java','-ea','-cp',cp,'io.eta.iconchanger.TestIcons',tmp],check=True)
