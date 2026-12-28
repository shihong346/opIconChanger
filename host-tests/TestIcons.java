package io.eta.iconchanger;

import android.content.*;
import android.content.pm.LauncherActivityInfo;
import android.graphics.Bitmap;
import android.graphics.drawable.*;
import android.os.Bundle;
import io.github.libxposed.api.XposedInterface.Chain;
import java.lang.reflect.Executable;
import java.nio.file.*;
import java.util.*;

public class TestIcons {
  static final String PKG = "com.eg.android.AlipayGphone";
  static final ComponentName TARGET = new ComponentName(PKG, "alias.Launch");
  static int checks;
  static void check(boolean ok, String what) {
    if (!ok) throw new AssertionError(what);
    checks++;
  }
  public static class Info {
    public final Bitmap icon;
    public final int color;
    public Object mUserHandle, badgeInfo, mMono;
    public int flags;
    public Info(Bitmap b, int color) {icon=b;this.color=color;}
    public Fast newIcon(int f, Context c) {return new Fast(this, f);}
  }
  public static final class ThemedInfo extends Info {
    ThemedInfo(){super(new Bitmap(3,144,140), 123);flags=17;badgeInfo=new Object();mUserHandle=new Object();mMono=new Object();}
  }
  public static final class Fast extends Drawable {
    Info info; int flags; boolean disabled;
    Fast(Info info,int flags){this.info=info;this.flags=flags;}
    public void setIsDisabled(boolean d){disabled=d;}
  }
  public static final class Item {
    public int itemType=0; public Info bitmap;
    public ComponentName getTargetComponent(){return TARGET;}
    public boolean isDisabled(){return true;}
  }
  static class Call implements Chain {
    Object self, result; int calls; List<Object> args; RuntimeException failure;
    Call(Object self, Object result, Object... a){this.self=self;this.result=result;args=Arrays.asList(a);}
    public Object getThisObject(){return self;}
    public List<Object> getArgs(){return args;}
    public Object getArg(int n){return args.get(n);}
    public Executable getExecutable(){return null;}
    public Object proceed(){calls++; if(failure!=null) throw failure; return result;}
    public Object proceed(Object[] a){throw new AssertionError();}
    public Object proceedWith(Object o){throw new AssertionError();}
    public Object proceedWith(Object o,Object[] a){throw new AssertionError();}
  }
  static Bundle index(long generation, String... active){
    Bundle b = new Bundle(); b.putLong("generation",generation);
    b.putStringArrayList("active14",new ArrayList<>(Arrays.asList(active))); return b;
  }
  public static void main(String[] argv) throws Throwable {
    try {run(Path.of(argv[0]));} finally {IconStore.WORKER.shutdownNow();}
    System.out.println("PASS: "+checks+" assertions, production callbacks + real libxposed Chain + Android doubles");
  }
  static void run(Path root) throws Throwable {
    Context ctx=new Context(); int[] start={0};
    IconStore store = new IconStore(c -> start[0]++, root.toFile());
    IconCallbacks cb = new IconCallbacks(store, Info.class);
    ThemedInfo old = new ThemedInfo(); LauncherActivityInfo info = new LauncherActivityInfo(TARGET);
    check(store.get(ctx,TARGET)==null && store.get(ctx,TARGET)==null && start[0]==1,"cold load schedules once");
    check(IconKeys.readablePng(root.toFile(),PKG)==null,"missing file");
    Path file=root.resolve(PKG+".png");
    Files.createFile(file);
    check(IconKeys.readablePng(root.toFile(),PKG)==null,"empty file");
    Files.write(file,new byte[]{24});
    check(IconKeys.readablePng(root.toFile(),PKG).equals(file.toFile()),"existing PNG is accepted, not skipped");
    check(!IconKeys.validPackage("../bad.app") && !IconKeys.validKey("clear:"+PKG),"only package/component keys");
    Set<String> changed = new HashSet<>();
    store.sync(ctx,index(1,PKG),changed);
    check(changed.equals(Set.of(PKG)),"cold-start targeted refresh");
    Call load=new Call(null,old,ctx,info); Info result=(Info)cb.load(load);
    check(load.calls==1 && result!=old && result.icon.id==24,"two args plus existing local file");
    check(result.icon.w==144 && result.icon.h==140 && result.color==123,"dimensions and color");
    check(result.mUserHandle==old.mUserHandle && result.badgeInfo==old.badgeInfo && result.flags==17,"user and badges");
    check(result.mMono==null && old.mMono!=null && old.icon.id==3,"no theme override or shared mutation");
    int reads=ctx.resolver.reads;
    check(store.get(ctx,new ComponentName("other.app","Main"))==null && ctx.resolver.reads==reads,"no unrelated IPC");
    for (Object[] a : new Object[][]{{},{ctx},{ctx,info,4},{null,info},{ctx,null},{ctx,"bad"},{ctx,new LauncherActivityInfo(null)}}) {
      Call c=new Call(null,old,a);check(cb.load(c)==old && c.calls==1,"invalid args fallback");
    }
    Call failed=new Call(null,old,ctx,info);failed.failure=new RuntimeException("from launcher");
    try {cb.load(failed);throw new AssertionError();} catch(RuntimeException e){check(e==failed.failure && failed.calls==1,"unchanged original exception");}
    Call noOriginal=new Call(null,null,ctx,info);check(cb.load(noOriginal)==null && noOriginal.calls==1,"null original");
    ctx.resolver.data.put(IconStore.uri(PKG).s,new byte[]{42});
    ctx.resolver.data.put(IconStore.uri(TARGET.flattenToString()).s,new byte[]{55});
    store.sync(ctx,index(2,PKG,TARGET.flattenToString()),changed);
    check(store.get(ctx,TARGET).bitmap.id==55,"component before package");
    check(store.get(ctx,new ComponentName(PKG,"another.Alias")).bitmap.id==42,"package fallback for alias beats on-disk PNG");
    Item item=new Item();item.bitmap=old;
    Fast themed=old.newIcon(1,ctx); Call view=new Call(item,themed,3,ctx);
    Fast custom=(Fast)cb.display(view);
    check(view.calls==1 && custom!=themed && custom.info.icon.id==55,"display bypasses stale cache");
    check(custom.disabled && custom.flags==3 && item.bitmap==old,"disabled state, flags, no mutation");
    Call fancy=new Call(null,true,TARGET,custom,item);
    check(cb.fancy(fancy)==Boolean.FALSE && fancy.calls==0,"decline matching fancy drawable");
    check(cb.fancy(fancy)==Boolean.TRUE && fancy.calls==1,"single use binding");
    cb.display(new Call(item,themed,0,ctx));
    Call unrelated=new Call(null,true,TARGET,themed,item);
    check(cb.fancy(unrelated)==Boolean.TRUE && unrelated.calls==1,"different drawable stays themed");
    item.itemType=6;
    check(cb.display(new Call(item,themed,0,ctx))==themed,"leave shortcuts intact");
    check(cb.morph(new Call(null,themed,ctx,null,TARGET)) instanceof AdaptiveIconDrawable,"morph override");
    changed.clear();store.sync(ctx,index(3),changed);
    check(changed.contains(PKG) && store.get(ctx,TARGET)==null,"clearing wins over stale native PNG");
    check(cb.load(new Call(null,old,ctx,info))==old,"no match returns original");
    item.itemType=0;
    check(cb.display(new Call(item,themed,0,ctx))==themed,"cleared app displays theme");
    check(cb.morph(new Call(null,themed,ctx,null,TARGET))==themed,"no morph match");
    IconStore fallback=new IconStore(c->{},root.toFile());fallback.useNativeFallback(changed);
    check(fallback.get(ctx,TARGET).bitmap.id==24,"provider unavailable on startup");
    Files.write(file,new byte[]{0});ctx.resolver.data.clear();store.sync(ctx,index(4,PKG),changed);
    check(cb.load(new Call(null,old,ctx,info))==old,"undecodable image returns original");
  }
}
